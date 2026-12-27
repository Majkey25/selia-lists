package cz.teply.sheetset.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.teply.sheetset.LibraryUiState
import cz.teply.sheetset.R
import cz.teply.sheetset.data.BACKUP_FILE_BASENAME
import cz.teply.sheetset.data.MAX_TITLE_LENGTH
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.SelectionRequest
import cz.teply.sheetset.data.Setlist
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.settings.AppSettings
import cz.teply.sheetset.settings.ReaderLayout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

data class SheetSetActions(
    val importPdfs: (List<Uri>) -> Unit = {},
    val importPhotos: (List<Uri>, java.io.File?) -> Unit = { _, _ -> },
    val importScan: (Uri) -> Unit = {},
    val createSetlist: (String) -> Unit = {},
    val createSetlistWithScores: (String, List<String>, SelectionRequest) -> Unit = { _, _, _ -> },
    val appendSelection: (String, List<String>, SelectionRequest) -> Unit = { _, _, _ -> },
    val setlistSaves: Flow<Setlist> = emptyFlow(),
    val openScore: (Score, List<String>) -> Unit = { _, _ -> },
    val scorePreview: suspend (Score, Int, Boolean) -> android.graphics.Bitmap? = { _, _, _ -> null },
    val openScoreAt: (Score, Int, List<String>) -> Unit = { _, _, _ -> },
    val openSetlistScore: (String, Int) -> Unit = { _, _ -> },
    val closeReader: () -> Unit = {},
    val previousPage: (ReaderLayout) -> Unit = {},
    val nextPage: (ReaderLayout) -> Unit = {},
    val jumpToPage: (Int) -> Unit = {},
    val addBookmark: (String) -> Unit = {},
    val renameBookmark: (String, String) -> Unit = { _, _ -> },
    val deleteBookmark: (String) -> Unit = {},
    val saveAnnotations: (String, Int, DocumentAnnotations) -> Unit = { _, _, _ -> },
    val saveCrops: (String, cz.teply.sheetset.pdf.PageCrops) -> Unit = { _, _ -> },
    val exportPdf: (Uri) -> Unit = {},
    val renameScore: (String, String) -> Unit = { _, _ -> },
    val deleteScore: (String) -> Unit = {},
    val renameSetlist: (String, String) -> Unit = { _, _ -> },
    val deleteSetlist: (String) -> Unit = {},
    val updateScoreLabels: (String, List<String>) -> Unit = { _, _ -> },
    val updateSetlistLabels: (String, List<String>) -> Unit = { _, _ -> },
    val removeScore: (Setlist, Int) -> Unit = { _, _ -> },
    val reorderScores: (Setlist, List<String>) -> Unit = { _, _ -> },
    val updateSettings: (AppSettings) -> Unit = {},
    val selectLanguage: (String?) -> Unit = {},
    val createBackup: (Uri) -> Unit = {},
    val shareBackup: () -> Unit = {},
    val restoreBackup: (Uri) -> Unit = {},
)

@Composable
fun SheetSetApp(
    state: LibraryUiState,
    actions: SheetSetActions,
    windowLayout: WindowLayout = WindowLayout.COMPACT,
) {
    val errorMessage = state.error?.let { stringResource(it) }
    val snackbarHost = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        if (errorMessage != null) snackbarHost.showSnackbar(errorMessage)
    }

    Box(Modifier.fillMaxSize().imePadding()) {
        SheetSetContent(state, actions, windowLayout, snackbarHost)
    }
}

@Composable
private fun BoxScope.SheetSetContent(
    state: LibraryUiState,
    actions: SheetSetActions,
    windowLayout: WindowLayout,
    snackbarHost: SnackbarHostState,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var activeSetlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var createSetlist by rememberSaveable { mutableStateOf(false) }
    var librarySearching by rememberSaveable { mutableStateOf(false) }
    var librarySelecting by rememberSaveable { mutableStateOf(false) }
    var importOptions by rememberSaveable { mutableStateOf(false) }
    var pendingRestore by rememberSaveable { mutableStateOf<Uri?>(null) }
    var setlistName by rememberSaveable { mutableStateOf("") }
    val libraryState = rememberSaveableStateHolder()
    val capture = rememberScoreCapture(
        actions,
        libraryActive = state.reader == null && selectedTab == 0 && !importOptions && !state.loading,
    )
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
        actions.importPdfs,
    )
    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(actions.createBackup) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> pendingRestore = uri }
    val activeSetlist = state.catalog.setlists.firstOrNull { it.id == activeSetlistId }
    val resources = LocalResources.current
    if (selectedTab == 0 && state.reader == null) {
        LaunchedEffect(actions.setlistSaves, resources) {
            actions.setlistSaves.collectLatest { saved ->
                val result = snackbarHost.showSnackbar(
                    message = resources.getString(R.string.added_to_setlist, saved.name),
                    actionLabel = resources.getString(R.string.open_setlist),
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    activeSetlistId = saved.id
                    librarySearching = false
                    selectedTab = 1
                }
            }
        }
    }
    val closeCreateDialog = {
        setlistName = ""
        createSetlist = false
    }

    BackHandler(enabled = drawerState.isOpen || state.reader != null || librarySearching ||
        (selectedTab == 1 && activeSetlist != null)) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            state.reader != null -> actions.closeReader()
            librarySearching -> librarySearching = false
            activeSetlistId != null -> activeSetlistId = null
        }
    }

    val reader = state.reader
    val fullScreenSetlist = activeSetlist?.takeIf { selectedTab == 1 && windowLayout != WindowLayout.EXPANDED }
    if (reader != null) {
        ReaderScreen(reader, state.settings, windowLayout, actions)
    } else if (fullScreenSetlist != null) {
        SetlistDetail(
            setlist = fullScreenSetlist,
            scores = state.catalog.scores,
            actions = actions,
            busy = state.loading,
            selectionReceipts = state.catalog.selectionReceipts,
            failedSelection = state.failedSelection,
            onBack = { activeSetlistId = null },
        )
    }
    if (reader != null || fullScreenSetlist != null) {
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
        )
        return
    }

    SettingsDrawer(
        drawerState = drawerState,
        destination = if (selectedTab == 0) AppDestination.PDF else AppDestination.SETLISTS,
        settings = state.settings,
        onDestination = { destination ->
            selectedTab = if (destination == AppDestination.PDF) 0 else 1
            if (destination != AppDestination.PDF) librarySearching = false
        },
        onSettings = actions.updateSettings,
        onLanguage = actions.selectLanguage,
        onBackup = { backupLauncher.launch("$BACKUP_FILE_BASENAME.zip") },
        onShareBackup = actions.shareBackup,
        onRestore = {
            restoreLauncher.launch(
                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
            )
        },
    ) {
        Scaffold(
            snackbarHost = {
                if (windowLayout == WindowLayout.EXPANDED && selectedTab == 0) {
                    // Keep the preview's page controls available while the confirmation is visible.
                    Box(Modifier.fillMaxWidth()) {
                        SnackbarHost(snackbarHost, Modifier.fillMaxWidth(0.5f))
                    }
                } else {
                    SnackbarHost(snackbarHost)
                }
            },
            topBar = {
                Column {
                    SheetHeader(
                        title = if (selectedTab == 0) R.string.score_library else R.string.my_setlists,
                        actionLabel = if (selectedTab == 0) R.string.add_score else R.string.create,
                        actionDescription = if (selectedTab == 0) R.string.add_score else R.string.create,
                        actionIcon = R.drawable.ic_add_24,
                        actionEnabled = state.ready && !state.loading,
                        actionVisible = selectedTab != 0 || !librarySelecting,
                        onMenu = { scope.launch { drawerState.open() } },
                        onAction = {
                            if (selectedTab == 0) importOptions = true
                            else createSetlist = true
                        },
                    )
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            bottomBar = {
                if (windowLayout == WindowLayout.COMPACT) {
                    SheetNavigation(
                        windowLayout = windowLayout,
                        destination = if (selectedTab == 0) {
                            AppDestination.PDF
                        } else {
                            AppDestination.SETLISTS
                        },
                    ) { destination ->
                        selectedTab = if (destination == AppDestination.PDF) 0 else 1
                        if (destination != AppDestination.PDF) librarySearching = false
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (windowLayout != WindowLayout.COMPACT) {
                    SheetNavigation(
                        windowLayout = windowLayout,
                        destination = if (selectedTab == 0) {
                            AppDestination.PDF
                        } else {
                            AppDestination.SETLISTS
                        },
                    ) { destination ->
                        selectedTab = if (destination == AppDestination.PDF) 0 else 1
                        if (destination != AppDestination.PDF) librarySearching = false
                    }
                }
                if (!state.ready) {
                    Box(Modifier.weight(1f).fillMaxHeight())
                } else if (selectedTab == 0) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        libraryState.SaveableStateProvider("library") {
                            LibraryScreen(
                                scores = state.catalog.scores,
                                expanded = windowLayout == WindowLayout.EXPANDED,
                                preview = actions.scorePreview,
                                setlists = state.catalog.setlists,
                                busy = state.loading,
                                handleSelectionBack = drawerState.currentValue == DrawerValue.Closed &&
                                    drawerState.targetValue == DrawerValue.Closed,
                                selectionReceipts = state.catalog.selectionReceipts,
                                failedSelection = state.failedSelection,
                                onAddToSetlist = actions.appendSelection,
                                onCreateWithScores = actions.createSetlistWithScores,
                                emptyActions = {
                                    if (!importOptions && !state.loading) {
                                        ImportOptions(
                                            onFiles = { importLauncher.launch(arrayOf("application/pdf")) },
                                            onScan = capture.scan,
                                            onCamera = capture.camera,
                                            onGallery = capture.gallery,
                                            seliaScan = capture.seliaScan,
                                        )
                                    }
                                },
                                onOpen = actions.openScore,
                                onOpenBookmark = actions.openScoreAt,
                                onRename = actions.renameScore,
                                onDelete = actions.deleteScore,
                                onLabels = actions.updateScoreLabels,
                                searching = librarySearching,
                                onSearchingChange = { librarySearching = it },
                                onSelectionChange = { librarySelecting = it },
                                modifier = Modifier.widthIn(
                                    max = if (windowLayout == WindowLayout.EXPANDED) 1440.dp else 720.dp,
                                ).fillMaxHeight(),
                            )
                        }
                    }
                } else if (windowLayout == WindowLayout.EXPANDED) {
                    SetlistsScreen(
                        setlists = state.catalog.setlists,
                        onOpen = { activeSetlistId = it.id },
                        onRename = actions.renameSetlist,
                        onDelete = actions.deleteSetlist,
                        onLabels = actions.updateSetlistLabels,
                        handleSearchBack = drawerState.currentValue == DrawerValue.Closed &&
                            drawerState.targetValue == DrawerValue.Closed,
                        modifier = Modifier.width(360.dp).fillMaxHeight(),
                    )
                    VerticalDivider(Modifier.fillMaxHeight())
                    if (activeSetlist != null) {
                        SetlistDetail(
                            setlist = activeSetlist,
                            scores = state.catalog.scores,
                            actions = actions,
                            busy = state.loading,
                            selectionReceipts = state.catalog.selectionReceipts,
                            failedSelection = state.failedSelection,
                            onBack = { activeSetlistId = null },
                            modifier = Modifier.weight(1f),
                            embedded = true,
                            handleEditingBack = drawerState.currentValue == DrawerValue.Closed &&
                                drawerState.targetValue == DrawerValue.Closed,
                        )
                    } else {
                        Box(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        SetlistsScreen(
                            setlists = state.catalog.setlists,
                            onOpen = { activeSetlistId = it.id },
                            onRename = actions.renameSetlist,
                            onDelete = actions.deleteSetlist,
                            onLabels = actions.updateSetlistLabels,
                            handleSearchBack = drawerState.currentValue == DrawerValue.Closed &&
                                drawerState.targetValue == DrawerValue.Closed,
                            modifier = Modifier.widthIn(max = 720.dp).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }

    if (importOptions) {
        ImportSourceSheet(
            onDismiss = { importOptions = false },
            onFiles = { importLauncher.launch(arrayOf("application/pdf")) },
            onScan = capture.scan,
            onCamera = capture.camera,
            onGallery = capture.gallery,
            seliaScan = capture.seliaScan,
        )
    }

    if (createSetlist) {
        AlertDialog(
            onDismissRequest = closeCreateDialog,
            title = { Text(stringResource(R.string.new_setlist)) },
            text = {
                OutlinedTextField(
                    value = setlistName,
                    onValueChange = { setlistName = it.take(MAX_TITLE_LENGTH) },
                    label = { Text(stringResource(R.string.setlist_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = setlistName.isNotBlank(),
                    onClick = {
                        actions.createSetlist(setlistName)
                        closeCreateDialog()
                    },
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = closeCreateDialog) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(stringResource(R.string.restore_backup)) },
            text = { Text(stringResource(R.string.restore_backup_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestore = null
                        actions.restoreBackup(uri)
                    },
                ) {
                    Text(stringResource(R.string.restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
