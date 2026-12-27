package cz.teply.sheetset

import android.app.Application
import android.graphics.Bitmap
import android.util.LruCache
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.teply.sheetset.data.BACKUP_FILE_BASENAME
import cz.teply.sheetset.data.LibraryRepository
import cz.teply.sheetset.data.NewerBackupVersionException
import cz.teply.sheetset.data.Bookmark
import cz.teply.sheetset.data.PdfImport
import cz.teply.sheetset.data.ReaderPositionUpdate
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.SelectionRequest
import cz.teply.sheetset.data.Setlist
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.pdf.PageAnnotation
import cz.teply.sheetset.pdf.PageCrops
import cz.teply.sheetset.pdf.PdfExporter
import cz.teply.sheetset.pdf.PdfExportLimitException
import cz.teply.sheetset.pdf.PdfPageRenderer
import cz.teply.sheetset.pdf.PdfPageRequest
import cz.teply.sheetset.pdf.PdfSource
import cz.teply.sheetset.settings.PageFit
import cz.teply.sheetset.settings.AppSettings
import cz.teply.sheetset.settings.AppLanguages
import cz.teply.sheetset.settings.SettingsStore
import cz.teply.sheetset.settings.ReaderLayout
import cz.teply.sheetset.ui.ReaderPosition
import cz.teply.sheetset.ui.nextPosition
import cz.teply.sheetset.ui.previousPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.UUID

class SheetSetViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LibraryRepository(File(application.filesDir, "library"))
    private val settingsStore = SettingsStore(
        application.getSharedPreferences("sheetset-settings", Context.MODE_PRIVATE),
    )
    private val annotationSaveMutex = Mutex()
    private val annotationSaves = AnnotationSaveCoordinator(
        scope = viewModelScope,
        persistenceMutex = annotationSaveMutex,
        persist = repository::saveAnnotations,
    )
    private val libraryMutationMutex = Mutex()
    private var readerOpenJob: Job? = null
    private var neighborsJob: Job? = null
    private val pendingPositions = LinkedHashMap<String, ReaderPositionUpdate>()
    private var restoringBackup = false
    private val mutableState = MutableStateFlow(
        LibraryUiState(loading = true, ready = false, settings = settingsStore.load()),
    )
    val state = mutableState.asStateFlow()
    private val savedSetlists = MutableSharedFlow<Setlist>(extraBufferCapacity = 1)
    val setlistSaves = savedSetlists.asSharedFlow()

    init {
        launchAction { }
    }

    fun importPdfs(uris: List<Uri>) = launchAction {
        uris.forEach { uri -> repository.importPdf(pdfImport(uri)) }
    }

    fun importScan(uri: Uri) = launchAction(afterRestore = true) {
        val app = getApplication<Application>()
        repository.importPdf(PdfImport(captureName(R.string.scan_title), "application/pdf", null) {
            app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
        })
    }

    fun importPhotos(photos: List<Uri>, cameraFile: File?) = launchAction(
        afterRestore = true,
        onFinished = { cameraFile?.delete() },
    ) {
        val app = getApplication<Application>()
        withContext(Dispatchers.IO) {
            val pdf = File.createTempFile("photo-score-", ".pdf", app.cacheDir)
            try {
                pdf.outputStream().use { output ->
                    cz.teply.sheetset.pdf.writePhotoScore(app.contentResolver, photos, output)
                }
                repository.importPdf(PdfImport(captureName(R.string.photo_title), "application/pdf", pdf.length()) {
                    pdf.inputStream()
                })
            } finally {
                pdf.delete()
            }
        }
    }

    private fun captureName(label: Int): String {
        val timestamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
        return "${getApplication<Application>().getString(label)} $timestamp.pdf"
    }

    fun offerIncomingPdfs(uris: List<Uri>) {
        mutableState.update { if (it.incomingPdfs.isEmpty()) it.copy(incomingPdfs = uris) else it }
    }

    fun dismissIncomingPdfs() {
        mutableState.update { it.copy(incomingPdfs = emptyList()) }
    }

    fun confirmIncomingPdfs(uris: List<Uri>) {
        // A stale dialog callback must not approve different PDFs.
        if (state.value.incomingPdfs != uris) return
        dismissIncomingPdfs()
        if (uris.isNotEmpty()) importPdfs(uris)
    }

    fun createSetlist(name: String) = launchAction { repository.createSetlist(name) }

    fun createSetlistWithScores(name: String, scoreIds: List<String>, request: SelectionRequest) =
        launchAction(selectionId = request.id) {
            selectionSaved(request.id, repository.createSetlist(name, scoreIds, request))
        }

    private suspend fun selectionSaved(requestId: String, setlist: Setlist) {
        mutableState.update { it.copy(catalog = it.catalog.recordSelection(requestId)) }
        savedSetlists.emit(setlist)
    }

    fun renameScore(scoreId: String, title: String) = launchAction {
        repository.renameScore(scoreId, title)
    }

    fun deleteScore(scoreId: String) = launchAction {
        annotationSaves.discard(scoreId)
        repository.deleteScore(scoreId)
        covers.remove(scoreId)
    }

    fun updateScoreLabels(scoreId: String, labels: List<String>) = launchAction {
        repository.updateScoreLabels(scoreId, labels)
    }

    fun renameSetlist(setlistId: String, name: String) = launchAction {
        repository.renameSetlist(setlistId, name)
    }

    fun deleteSetlist(setlistId: String) = launchAction { repository.deleteSetlist(setlistId) }

    fun updateSetlistLabels(setlistId: String, labels: List<String>) = launchAction {
        repository.updateSetlistLabels(setlistId, labels)
    }

    fun addScores(setlistId: String, scoreIds: List<String>, request: SelectionRequest? = null) =
        launchAction(selectionId = request?.id) {
            val saved = repository.addScoresToSetlist(setlistId, scoreIds, request)
            if (request != null) selectionSaved(request.id, requireNotNull(saved))
        }

    fun removeScore(displayed: Setlist, index: Int) = launchAction {
        repository.removeScoreFromSetlist(displayed, index)
    }

    fun reorderScores(displayed: Setlist, scoreIds: List<String>) = launchAction {
        repository.reorderScores(displayed, scoreIds)
    }

    fun updateSettings(settings: AppSettings) {
        if (restoringBackup) return
        settingsStore.save(settings)
        mutableState.update { it.copy(settings = settings) }
    }

    // Keep thumbnails out of the reader's cache and bound work during fast scrolling.
    private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val covers = LruCache<String, Bitmap>(24)

    suspend fun scorePreview(score: Score, page: Int, large: Boolean) = withContext(previewDispatcher) {
        if (!large) covers.get(score.id)?.let { return@withContext it }
        val width = if (large) 768 else 144
        val height = if (large) 1024 else 200
        try {
            val source = PdfSource(repository.pdfFile(score))
            PdfPageRenderer().use { renderer ->
                val request = PdfPageRequest(source, page, width, height, PageFit.PAGE, 1f)
                renderer.render(request, maxPixels = width * height)?.bitmap?.also {
                    if (!large) covers.put(score.id, it)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // A missing page must not prevent opening the menu to repair or delete its entry.
        }
    }

    fun openScore(score: Score, scoreIds: List<String> = listOf(score.id)) {
        openReader(
            scoreIds,
            scoreIndex = scoreIds.indexOf(score.id),
            pageIndex = score.lastPageIndex,
            pagePart = score.lastPagePart,
        )
    }

    fun openScoreAt(score: Score, pageIndex: Int, scoreIds: List<String> = listOf(score.id)) {
        openReader(scoreIds, scoreIndex = scoreIds.indexOf(score.id), pageIndex = pageIndex, pagePart = 0)
    }

    fun jumpToPage(pageIndex: Int) {
        val reader = state.value.reader ?: return
        if (pageIndex !in 0 until reader.score.pageCount) return
        applyReaderPosition(reader, ReaderPosition(reader.scoreIndex, pageIndex, 0))
    }

    fun addBookmark(title: String) {
        val reader = state.value.reader ?: return
        launchAction {
            repository.addBookmark(
                reader.score.id,
                Bookmark(UUID.randomUUID().toString(), title, reader.pageIndex),
            )
        }
    }

    fun renameBookmark(bookmarkId: String, title: String) {
        val scoreId = state.value.reader?.score?.id ?: return
        launchAction { repository.renameBookmark(scoreId, bookmarkId, title) }
    }

    fun deleteBookmark(bookmarkId: String) {
        val scoreId = state.value.reader?.score?.id ?: return
        launchAction { repository.deleteBookmark(scoreId, bookmarkId) }
    }

    fun openSetlistScore(setlistId: String, scoreIndex: Int) {
        val ids = state.value.catalog.setlists.firstOrNull { it.id == setlistId }?.scoreIds ?: return
        openReader(ids, scoreIndex, pageIndex = 0, pagePart = 0)
    }

    fun closeReader() {
        val opening = readerOpenJob?.isActive == true
        readerOpenJob?.cancel()
        readerOpenJob = null
        neighborsJob?.cancel()
        mutableState.update { it.copy(reader = null, loading = if (opening) false else it.loading) }
    }

    fun nextPage(layout: ReaderLayout) {
        movePage(layout, forward = true)
    }

    fun previousPage(layout: ReaderLayout) {
        movePage(layout, forward = false)
    }

    private fun movePage(layout: ReaderLayout, forward: Boolean) {
        val currentState = state.value
        val reader = currentState.reader ?: return
        val pageCounts = reader.pageCounts(currentState.catalog)
        val current = ReaderPosition(reader.scoreIndex, reader.pageIndex, reader.pagePart)
        val target = if (forward) {
            nextPosition(current, pageCounts, layout)
        } else {
            previousPosition(current, pageCounts, layout)
        } ?: return
        applyReaderPosition(reader, target)
    }

    private fun applyReaderPosition(reader: ReaderUiState, target: ReaderPosition) {
        openReader(reader.scoreIds, target.scoreIndex, target.pageIndex, target.pagePart)
    }

    fun saveAnnotations(
        scoreId: String,
        pageIndex: Int,
        annotations: DocumentAnnotations,
    ) {
        if (restoringBackup) return
        val pageAnnotations = annotations.pages[pageIndex].orEmpty()
        mutableState.update { current ->
            current.mergePageAnnotations(scoreId, pageIndex, pageAnnotations)
        }
        val latest = state.value.reader?.loadedScore(scoreId)?.annotations ?: annotations
        observeSave(scoreId, annotationSaves.enqueue(scoreId, pageIndex, pageAnnotations, latest))
    }

    fun saveCrops(scoreId: String, crops: PageCrops) {
        if (restoringBackup) return
        val reader = state.value.reader?.takeIf { it.score.id == scoreId } ?: return
        if (reader.annotations.crops == crops) return
        mutableState.update { current ->
            val shown = current.reader?.takeIf { it.score.id == scoreId } ?: return@update current
            current.copy(reader = shown.copy(annotations = shown.annotations.copy(crops = crops)))
        }
        observeSave(scoreId, annotationSaves.enqueue(scoreId, reader.annotations) { it.copy(crops = crops) })
    }

    private fun observeSave(scoreId: String, result: kotlinx.coroutines.Deferred<Unit>) {
        result.invokeOnCompletion { error ->
            if (error != null && error !is CancellationException) {
                viewModelScope.launch {
                    if (annotationSaves.isLatest(scoreId, result)) {
                        mutableState.update { it.copy(error = R.string.action_failed) }
                    }
                }
            }
        }
    }

    fun exportPdf(uri: Uri) {
        if (restoringBackup) return
        val reader = state.value.reader ?: return
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                writeExport(uri) { temporary ->
                    PdfExporter.export(
                        reader.file,
                        { temporary.outputStream() },
                        reader.annotations,
                        requireNotNull(ResourcesCompat.getFont(getApplication<Application>(), R.font.noto_music_regular)),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: PdfExportLimitException) {
                mutableState.update { it.copy(error = R.string.pdf_export_limit_reached) }
            } catch (_: Exception) {
                mutableState.update { it.copy(error = R.string.action_failed) }
            } finally {
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    fun createBackup(uri: Uri) {
        if (restoringBackup) return
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                annotationSaves.awaitLatest()
                val languageTag = currentLanguageTag()
                val settings = state.value.settings
                writeExport(uri) { temporary ->
                    temporary.outputStream().use { output ->
                        repository.createBackup(output, settings, languageTag)
                    }
                }
                mutableState.update { it.copy(loading = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = R.string.action_failed) }
            }
        }
    }

    private suspend fun writeExport(uri: Uri, generate: suspend (File) -> Unit): Unit = withContext(Dispatchers.IO) {
        val application = getApplication<Application>()
        val temporary = File.createTempFile("export-", ".tmp", application.cacheDir)
        try {
            // Opening the provider with truncation can immediately erase the previous document.
            generate(temporary)
            check(temporary.length() > 0)
            temporary.inputStream().use { input ->
                currentCoroutineContext().ensureActive()
                val output = application.contentResolver.openOutputStream(uri, "wt")
                    ?: throw FileNotFoundException(uri.toString())
                output.use { input.copyTo(it) }
            }
        } finally {
            temporary.delete()
        }
    }

    fun createSharedBackup(onReady: (Uri) -> Unit) {
        if (restoringBackup) return
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            val application = getApplication<Application>()
            try {
                annotationSaves.awaitLatest()
                val languageTag = currentLanguageTag()
                val settings = state.value.settings
                val uri = withContext(Dispatchers.IO) {
                    createSharedBackupFile(application, settings, languageTag)
                }
                mutableState.update { it.copy(loading = false) }
                onReady(uri)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = R.string.action_failed) }
            }
        }
    }

    fun restoreBackup(uri: Uri) {
        if (restoringBackup) return
        restoringBackup = true
        readerOpenJob?.cancel()
        readerOpenJob = null
        neighborsJob?.cancel()
        mutableState.update { it.copy(loading = true, error = null, reader = null) }
        viewModelScope.launch {
            try {
                libraryMutationMutex.withLock {
                    val application = getApplication<Application>()
                    annotationSaves.awaitLatest()
                    val metadata = withContext(Dispatchers.IO) {
                        val input = application.contentResolver.openInputStream(uri)
                            ?: throw FileNotFoundException(uri.toString())
                        input.use { backup -> repository.restoreBackup(backup) }
                    }
                    annotationSaves.discardAll()
                    withContext(previewDispatcher) { covers.evictAll() }
                    pendingPositions.clear()
                    val catalog = repository.load()
                    mutableState.update {
                        it.copy(
                            catalog = catalog,
                            reader = null,
                            loading = false,
                            settings = metadata?.settings ?: it.settings,
                        )
                    }
                    metadata?.let {
                        settingsStore.save(it.settings)
                        AppLanguages.select(application, it.languageTag)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: NewerBackupVersionException) {
                mutableState.update { it.copy(loading = false, error = R.string.backup_needs_update) }
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = R.string.action_failed) }
            } finally {
                restoringBackup = false
            }
        }
    }

    private fun launchAction(
        afterRestore: Boolean = false,
        selectionId: String? = null,
        onFinished: () -> Unit = {},
        action: suspend () -> Unit,
    ) {
        // A tap can reach the old dialog before the restore progress indicator is drawn.
        if (restoringBackup && !afterRestore) {
            if (selectionId != null) mutableState.update { it.copy(failedSelection = selectionId) }
            return
        }
        viewModelScope.launch {
            libraryMutationMutex.withLock {
                mutableState.update {
                    it.copy(loading = true, error = null, failedSelection = it.failedSelection.takeUnless { id -> id == selectionId })
                }
                try {
                    val failed = try {
                        action()
                        false
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        true
                    }
                    val catalog = repository.load()
                    mutableState.update {
                        // Catalog edits leave positions unchanged; queued page saves may be newer.
                        val localScores = it.catalog.scores.associateBy(Score::id)
                        val updatedCatalog = catalog.copy(scores = catalog.scores.map { score ->
                            val local = localScores[score.id] ?: return@map score
                            score.copy(
                                lastPageIndex = local.lastPageIndex,
                                lastPagePart = local.lastPagePart,
                                lastViewedAtEpochMs = local.lastViewedAtEpochMs,
                            )
                        })
                        it.copy(
                            catalog = updatedCatalog,
                            reader = it.reader?.refreshed(updatedCatalog),
                            loading = restoringBackup,
                            ready = true,
                            error = if (failed) R.string.action_failed else null,
                            failedSelection = if (failed && selectionId != null) selectionId else it.failedSelection,
                        )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    mutableState.update {
                        it.copy(
                            loading = restoringBackup,
                            ready = true,
                            error = R.string.action_failed,
                            failedSelection = selectionId ?: it.failedSelection,
                        )
                    }
                }
            }
        }.invokeOnCompletion { onFinished() }
    }

    private fun openReader(
        scoreIds: List<String>,
        scoreIndex: Int,
        pageIndex: Int,
        pagePart: Int,
    ) {
        if (restoringBackup) return
        val scoreId = scoreIds.getOrNull(scoreIndex) ?: return
        val opening = readerOpenJob?.isActive == true
        readerOpenJob?.cancel()
        readerOpenJob = null
        val loaded = state.value.reader?.loadedScore(scoreId)
        if (loaded != null) {
            if (opening) mutableState.update { it.copy(loading = false) }
            showReader(loaded, scoreIds, scoreIndex, pageIndex, pagePart)
            return
        }
        readerOpenJob = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val score = loadScore(scoreId)
                mutableState.update { it.copy(loading = false) }
                showReader(score, scoreIds, scoreIndex, pageIndex, pagePart)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, error = R.string.action_failed) }
            }
        }
    }

    private suspend fun loadScore(scoreId: String): LoadedScore {
        val score = state.value.catalog.scores.firstOrNull { it.id == scoreId }
            ?: throw IllegalArgumentException("Score does not exist")
        val file = withContext(Dispatchers.IO) { repository.pdfFile(score) }
        val annotations = annotationSaveMutex.withLock {
            annotationSaves.pendingAnnotations(scoreId) ?: repository.loadAnnotations(scoreId)
        }
        return LoadedScore(file, score.pageCount, annotations)
    }

    /** Turns to a loaded score at once. Storage catches up afterwards. */
    private fun showReader(
        loaded: LoadedScore,
        scoreIds: List<String>,
        scoreIndex: Int,
        pageIndex: Int,
        pagePart: Int,
    ) {
        val position = ReaderPositionUpdate(scoreIds[scoreIndex], pageIndex, pagePart, System.currentTimeMillis())
        mutableState.update { it.showReader(loaded, scoreIds, scoreIndex, position) }
        saveReaderPosition(position)
        loadNeighbors()
    }

    private fun saveReaderPosition(position: ReaderPositionUpdate) {
        val saveQueued = pendingPositions.isNotEmpty()
        pendingPositions[position.scoreId] = position
        // One waiting save is enough. It takes the newest position of every score when its turn comes.
        if (saveQueued) return
        viewModelScope.launch {
            libraryMutationMutex.withLock {
                val positions = pendingPositions.values.toList()
                pendingPositions.clear()
                try {
                    repository.saveReaderPositions(positions)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    mutableState.update { it.copy(error = R.string.action_failed) }
                }
            }
        }
    }

    /** Loads the scores on both sides, so crossing into them needs no storage. */
    private fun loadNeighbors() {
        neighborsJob?.cancel()
        val missing = state.value.reader?.let { it.neighborIds() - it.nearby.keys }.orEmpty()
        if (missing.isEmpty()) return
        neighborsJob = viewModelScope.launch {
            for (scoreId in missing) {
                val loaded = try {
                    loadScore(scoreId)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Turning to this score loads it again and reports the error.
                    continue
                }
                // A turn or a closed reader cancels this job, so the result still belongs to a neighbor.
                mutableState.update { current ->
                    val reader = current.reader ?: return@update current
                    current.copy(reader = reader.copy(nearby = reader.nearby + (scoreId to loaded)))
                }
            }
        }
    }

    private suspend fun createSharedBackupFile(
        application: Application,
        settings: AppSettings,
        languageTag: String?,
    ): Uri = sharedBackupMutex.withLock {
        val directory = File(application.cacheDir, "shared-backups")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Could not create share directory")
        }
        val files = directory.listFiles().orEmpty().filter { file ->
            val name = file.name.removePrefix(".")
            file.isFile && (name.startsWith(BACKUP_FILE_BASENAME) ||
                name.startsWith("SeliaLists-Backup") || name.startsWith("SheetSet-Backup"))
        }
        val oldestAllowed = System.currentTimeMillis() - SHARED_BACKUP_MAX_AGE_MS
        files.filter { !it.name.startsWith(".") && it.extension == "zip" }
            .sortedByDescending(File::lastModified)
            .forEachIndexed { index, file ->
                if (index >= MAX_SHARED_BACKUPS - 1 || file.lastModified() < oldestAllowed) {
                    if (!file.delete()) throw IllegalStateException("Could not remove old shared backup")
                }
            }
        files.filter { it.name.startsWith(".") && it.extension == "tmp" }
            .forEach { file ->
                if (!file.delete()) throw IllegalStateException("Could not remove unfinished shared backup")
            }
        val temporary = File.createTempFile(".$BACKUP_FILE_BASENAME-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                repository.createBackup(output, settings, languageTag)
            }
            val destination = File(
                directory,
                temporary.name.removePrefix(".").removeSuffix(".tmp") + ".zip",
            )
            if (!temporary.renameTo(destination)) {
                throw IllegalStateException("Could not prepare shared backup")
            }
            // FileProvider caches its roots per authority. Resolve them from the same
            // process context as the provider, even when a caller wraps the cache directory.
            FileProvider.getUriForFile(
                application.applicationContext,
                "${application.packageName}.files",
                destination,
            )
        } finally {
            temporary.delete()
        }
    }

    private companion object {
        // Cache cleanup must not delete another ViewModel's unfinished export.
        val sharedBackupMutex = Mutex()
        const val MAX_SHARED_BACKUPS = 3
        const val SHARED_BACKUP_MAX_AGE_MS = 24L * 60L * 60L * 1_000L
    }

    private suspend fun pdfImport(uri: Uri): PdfImport = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val fallbackName = getApplication<Application>().getString(R.string.untitled_pdf_file)
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { fallbackName }
        var size: Long? = null
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0 && !cursor.isNull(nameColumn)) name = cursor.getString(nameColumn)
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
            }
        }
        if (name.isBlank()) name = fallbackName
        PdfImport(name, resolver.getType(uri), size) {
            resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
        }
    }
}

private fun AndroidViewModel.currentLanguageTag(): String? =
    AppLanguages.currentTag(getApplication())
