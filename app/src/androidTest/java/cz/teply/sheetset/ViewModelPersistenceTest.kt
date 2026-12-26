package cz.teply.sheetset

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cz.teply.sheetset.data.LibraryRepository
import cz.teply.sheetset.data.PdfImport
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.validatePdfFile
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.pdf.InkAnnotation
import cz.teply.sheetset.pdf.InkKind
import cz.teply.sheetset.pdf.NormalizedPoint
import cz.teply.sheetset.settings.AppLanguages
import cz.teply.sheetset.settings.AppSettings
import cz.teply.sheetset.settings.ReaderLayout
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewModelPersistenceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var root: File
    private lateinit var application: IsolatedApplication
    private lateinit var viewModel: SheetSetViewModel
    private lateinit var repository: LibraryRepository
    private lateinit var score: Score
    private val original = DocumentAnnotations(mapOf(0 to listOf(ink("original"))))

    @Before
    fun setUp(): Unit = runBlocking {
        root = File(instrumentation.targetContext.cacheDir, "shared-backups/persistence-${UUID.randomUUID()}")
        check(root.mkdirs())
        application = IsolatedApplication(instrumentation.targetContext, root)
        val initialRepository = LibraryRepository(File(application.filesDir, "library"))
        val pdf = File(root, "source.pdf")
        val document = PdfDocument()
        try {
            repeat(2) { index ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(300, 400, index + 1).create())
                document.finishPage(page)
            }
            pdf.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        score = initialRepository.importPdf(
            PdfImport("Source.pdf", "application/pdf", pdf.length(), pdf::inputStream),
        )
        initialRepository.saveAnnotations(score.id, original)
        instrumentation.runOnMainSync { viewModel = SheetSetViewModel(application) }
        repository = SheetSetViewModel::class.java.getDeclaredField("repository")
            .apply { isAccessible = true }.get(viewModel) as LibraryRepository
        awaitState { !it.loading }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        if (::viewModel.isInitialized) {
            val job = viewModel.viewModelScope.coroutineContext[Job]
            instrumentation.runOnMainSync { viewModel.viewModelScope.cancel() }
            job?.join()
        }
        if (::application.isInitialized) {
            instrumentation.targetContext.deleteSharedPreferences("${root.name}-sheetset-settings")
        }
        if (::root.isInitialized) root.deleteRecursively()
    }

    @Test
    fun reopeningFailedSaveRetainsBothStrokesAfterRetry() = runBlocking {
        instrumentation.runOnMainSync { viewModel.openScore(score) }
        awaitState { it.reader != null }
        val annotationsDirectory = File(application.filesDir, "library/annotations")
        val savedDirectory = File(application.filesDir, "library/annotations-before-failure")
        check(annotationsDirectory.renameTo(savedDirectory))
        annotationsDirectory.writeText("Block annotation writes with a regular file")
        val firstEdit = original.withPage(0, original.pages.getValue(0) + ink("first"))
        try {
            instrumentation.runOnMainSync { viewModel.saveAnnotations(score.id, 0, firstEdit) }
            awaitState { it.error != null }
        } finally {
            check(annotationsDirectory.delete())
            check(savedDirectory.renameTo(annotationsDirectory))
        }

        instrumentation.runOnMainSync {
            viewModel.closeReader()
            viewModel.openScore(score)
        }
        val reopened = requireNotNull(awaitState { it.reader != null && !it.loading }.reader)
        assertEquals(firstEdit, reopened.annotations)
        val secondEdit = reopened.annotations.withPage(0, reopened.annotations.pages.getValue(0) + ink("second"))
        instrumentation.runOnMainSync { viewModel.saveAnnotations(score.id, 0, secondEdit) }
        withTimeout(5_000) {
            while (repository.loadAnnotations(score.id) != secondEdit) delay(10)
        }
        assertEquals(
            listOf("original", "first", "second"),
            repository.loadAnnotations(score.id).pages.getValue(0).map { it.id },
        )
    }

    @Test
    fun closeAndSupersedingOpenCancelPendingReaderLoads() = runBlocking {
        val mutex = SheetSetViewModel::class.java.getDeclaredField("annotationSaveMutex")
            .apply { isAccessible = true }.get(viewModel) as Mutex
        mutex.lock()
        val closed: Job
        try {
            instrumentation.runOnMainSync { viewModel.openScore(score) }
            closed = readerOpenJob()
            instrumentation.runOnMainSync { viewModel.closeReader() }
        } finally {
            mutex.unlock()
        }
        withTimeout(5_000) { closed.join() }
        assertNull(viewModel.state.value.reader)
        assertFalse(viewModel.state.value.loading)

        mutex.lock()
        val superseded: Job
        val latest: Job
        try {
            instrumentation.runOnMainSync { viewModel.openScoreAt(score, 0) }
            superseded = readerOpenJob()
            instrumentation.runOnMainSync { viewModel.openScoreAt(score, 1) }
            latest = readerOpenJob()
        } finally {
            mutex.unlock()
        }
        withTimeout(5_000) {
            latest.join()
            superseded.join()
        }
        assertEquals(1, viewModel.state.value.reader?.pageIndex)
    }

    @Test
    fun delayedBookmarkRefreshPreservesLatestPositionAfterReaderCloses() = runBlocking {
        instrumentation.runOnMainSync { viewModel.openScore(score) }
        awaitState { it.reader != null && !it.loading }
        val mutex = repositoryMutex()
        mutex.lock()
        try {
            instrumentation.runOnMainSync {
                viewModel.addBookmark("Keep this passage")
                viewModel.nextPage(ReaderLayout.SINGLE)
                viewModel.closeReader()
            }
        } finally {
            mutex.unlock()
        }
        awaitQueuedSaves()

        val savedScore = repository.load().scores.single()
        assertEquals(1, savedScore.lastPageIndex)
        assertEquals(1, savedScore.bookmarks.size)
        val visibleScore = viewModel.state.value.catalog.scores.single()
        assertEquals(savedScore, visibleScore)
        instrumentation.runOnMainSync { viewModel.openScore(visibleScore) }
        assertEquals(1, awaitState { it.reader != null && !it.loading }.reader?.pageIndex)
    }

    @Test
    fun turnsStayImmediateWhileStorageIsBusyAndKeepTheLastPosition() = runBlocking {
        openSetlist(listOf(score.id, score.id))
        val mutex = mutationMutex()
        mutex.lock()
        try {
            instrumentation.runOnMainSync {
                viewModel.nextPage(ReaderLayout.SINGLE)
                viewModel.nextPage(ReaderLayout.SINGLE)
            }
            val reader = requireNotNull(viewModel.state.value.reader)
            assertEquals(1, reader.scoreIndex)
            assertEquals(0, reader.pageIndex)
        } finally {
            mutex.unlock()
        }
        awaitQueuedSaves()
        assertEquals(0, repository.load().scores.single().lastPageIndex)
        assertEquals(0, viewModel.state.value.catalog.scores.single().lastPageIndex)
        assertEquals(null, viewModel.state.value.error)
    }

    @Test
    fun preparedNeighborOpensWithoutStorageAndKeepsEveryStroke() = runBlocking {
        val source = File(root, "source.pdf")
        instrumentation.runOnMainSync { viewModel.importPdfs(listOf(Uri.fromFile(source))) }
        val second = awaitState { !it.loading && it.catalog.scores.size == 2 }.catalog.scores.last()
        openSetlist(listOf(score.id, second.id))
        awaitState { it.reader?.nearby?.containsKey(second.id) == true }
        val storage = repositoryMutex()
        storage.lock()
        try {
            instrumentation.runOnMainSync {
                viewModel.nextPage(ReaderLayout.SINGLE)
                viewModel.nextPage(ReaderLayout.SINGLE)
            }
            val opened = requireNotNull(viewModel.state.value.reader)
            assertEquals(second.id, opened.score.id)
            assertEquals(0, opened.pageIndex)
            assertTrue(opened.annotations.pages.isEmpty())

            instrumentation.runOnMainSync {
                viewModel.previousPage(ReaderLayout.SINGLE)
                val first = requireNotNull(viewModel.state.value.reader)
                viewModel.saveAnnotations(score.id, 1, first.annotations.withPage(1, listOf(ink("before-turn"))))
                viewModel.nextPage(ReaderLayout.SINGLE)
                // The stroke that was still under the finger during the turn.
                viewModel.saveAnnotations(score.id, 0, first.annotations.withPage(0, listOf(ink("after-turn"))))
                viewModel.previousPage(ReaderLayout.SINGLE)
            }
            val returned = requireNotNull(viewModel.state.value.reader)
            assertEquals(score.id, returned.score.id)
            assertEquals(1, returned.pageIndex)
            assertEquals(listOf("before-turn"), returned.annotations.pages.getValue(1).map { it.id })
            assertEquals(listOf("after-turn"), returned.annotations.pages.getValue(0).map { it.id })
        } finally {
            storage.unlock()
        }
        awaitQueuedSaves()
        withTimeout(5_000) { annotationSaves().awaitLatest() }
        val persisted = repository.loadAnnotations(score.id)
        assertEquals(listOf("before-turn"), persisted.pages.getValue(1).map { it.id })
        assertEquals(listOf("after-turn"), persisted.pages.getValue(0).map { it.id })
        assertEquals(listOf(1, 0), repository.load().scores.map(Score::lastPageIndex))
        assertEquals(null, viewModel.state.value.error)
    }

    @Test
    fun deletingAnotherScoreKeepsPageTurnsWorking() = runBlocking {
        val source = File(root, "source.pdf")
        instrumentation.runOnMainSync {
            viewModel.importPdfs(listOf(Uri.fromFile(source), Uri.fromFile(source)))
        }
        val (_, second, third) = awaitState { !it.loading && it.catalog.scores.size == 3 }.catalog.scores
        openSetlist(listOf(score.id, second.id, third.id))
        instrumentation.runOnMainSync { viewModel.deleteScore(second.id) }
        awaitState { !it.loading && it.catalog.scores.size == 2 }
        instrumentation.runOnMainSync {
            viewModel.nextPage(ReaderLayout.SINGLE)
            viewModel.nextPage(ReaderLayout.SINGLE)
        }
        assertEquals(third.id, awaitState { it.reader?.scoreIndex == 1 }.reader?.score?.id)
    }

    @Test
    fun deletionThatFinishesWhileAScoreOpensDoesNotBlockPageTurns() = runBlocking {
        val source = File(root, "source.pdf")
        instrumentation.runOnMainSync {
            viewModel.importPdfs(listOf(Uri.fromFile(source), Uri.fromFile(source)))
        }
        val (_, second, third) = awaitState { !it.loading && it.catalog.scores.size == 3 }.catalog.scores
        val mutex = SheetSetViewModel::class.java.getDeclaredField("annotationSaveMutex")
            .apply { isAccessible = true }.get(viewModel) as Mutex
        mutex.lock()
        try {
            instrumentation.runOnMainSync {
                viewModel.deleteScore(second.id)
                viewModel.openScore(score, listOf(second.id, score.id, second.id, third.id))
            }
            awaitState { it.catalog.scores.size == 2 }
        } finally {
            mutex.unlock()
        }
        val opened = requireNotNull(awaitState { it.reader != null }.reader)
        assertEquals(listOf(score.id, third.id), opened.scoreIds)
        assertEquals(0, opened.scoreIndex)
        instrumentation.runOnMainSync {
            viewModel.nextPage(ReaderLayout.SINGLE)
            viewModel.nextPage(ReaderLayout.SINGLE)
        }
        assertEquals(third.id, awaitState { it.reader?.scoreIndex == 1 }.reader?.score?.id)
    }

    @Test
    fun failedSecondImportStillPublishesFirstCommittedScore() = runBlocking {
        val valid = File(root, "source.pdf")
        val malformed = File(root, "malformed.pdf").apply { writeText("Not a PDF") }
        instrumentation.runOnMainSync {
            viewModel.importPdfs(listOf(Uri.fromFile(valid), Uri.fromFile(malformed)))
        }
        val failed = awaitState { it.error != null && !it.loading }
        val committed = repository.load()
        assertEquals(2, committed.scores.size)
        assertEquals(committed, failed.catalog)
        assertTrue(committed.scores.all { repository.pdfFile(it).isFile })
    }

    @Test
    fun restoreRejectsReaderOpensAndMutationsUntilReplacementCompletes() = runBlocking {
        val backup = File(root, "restore.zip")
        backup.outputStream().use { repository.createBackup(it, AppSettings(), AppLanguages.currentTag(application)) }
        val newer = DocumentAnnotations(mapOf(0 to listOf(ink("current"))))
        repository.saveAnnotations(score.id, newer)
        val mutex = repositoryMutex()
        mutex.lock()
        val oldOpen: Job
        try {
            instrumentation.runOnMainSync { viewModel.openScore(score) }
            oldOpen = readerOpenJob()
            instrumentation.runOnMainSync {
                viewModel.restoreBackup(Uri.fromFile(backup))
                viewModel.openScore(score)
                viewModel.createSetlist("Must not be created")
                viewModel.renameScore(score.id, "Must not be renamed")
                viewModel.saveAnnotations(score.id, 0, newer)
                viewModel.updateSettings(AppSettings(keepScreenAwake = false))
            }
            assertNull(viewModel.state.value.reader)
            assertTrue(viewModel.state.value.loading)
        } finally {
            mutex.unlock()
        }

        withTimeout(5_000) { oldOpen.join() }
        val restored = awaitState { !it.loading }
        assertEquals(null, restored.error)
        assertNull(restored.reader)
        assertTrue(restored.catalog.setlists.isEmpty())
        assertEquals(score.title, restored.catalog.scores.single().title)
        assertEquals(AppSettings(), restored.settings)
        assertEquals(original, repository.loadAnnotations(score.id))
        instrumentation.runOnMainSync { viewModel.openScore(score) }
        assertEquals(original, awaitState { it.reader != null }.reader?.annotations)
    }

    @Test
    fun failedGenerationPreservesPreviousDocuments() = runBlocking {
        instrumentation.runOnMainSync { viewModel.openScore(score) }
        awaitState { it.reader != null && !it.loading }
        check(repository.pdfFile(score).delete())

        val backup = File(root, "previous.zip").apply { writeText("old backup") }
        instrumentation.runOnMainSync { viewModel.createBackup(Uri.fromFile(backup)) }
        assertEquals(R.string.action_failed, awaitState { !it.loading }.error)
        assertEquals("old backup", backup.readText())

        val pdf = File(root, "previous.pdf").apply { writeText("old PDF") }
        instrumentation.runOnMainSync { viewModel.exportPdf(Uri.fromFile(pdf)) }
        assertEquals(R.string.action_failed, awaitState { !it.loading }.error)
        assertEquals("old PDF", pdf.readText())
        assertTrue(application.cacheDir.listFiles().orEmpty().none { it.name.startsWith("export-") })
    }

    @Test
    fun shorterBackupAndPdfReplacePreviousContents() = runBlocking {
        val oldSize = 1_048_576L
        fun destination(name: String) = File(root, name).apply {
            RandomAccessFile(this, "rw").use { it.setLength(oldSize) }
        }
        val backup = destination("backup.zip")
        instrumentation.runOnMainSync { viewModel.createBackup(Uri.fromFile(backup)) }
        assertNull(awaitState { !it.loading }.error)
        assertTrue(backup.length() < oldSize)
        val restored = LibraryRepository(File(root, "restored"))
        backup.inputStream().use { restored.restoreBackup(it) }
        assertEquals(original, restored.loadAnnotations(score.id))

        instrumentation.runOnMainSync { viewModel.openScore(score) }
        awaitState { it.reader != null && !it.loading }
        val pdf = destination("export.pdf")
        instrumentation.runOnMainSync { viewModel.exportPdf(Uri.fromFile(pdf)) }
        assertNull(awaitState { !it.loading }.error)
        assertTrue(pdf.length() < oldSize)
        assertEquals(2, validatePdfFile(pdf))
        assertTrue(application.cacheDir.listFiles().orEmpty().none { it.name.startsWith("export-") })
    }

    @Test
    fun overlappingSharesPublishDistinctCompleteArchives() = runBlocking {
        val first = CompletableDeferred<Uri>()
        val second = CompletableDeferred<Uri>()
        val mutex = repositoryMutex()
        mutex.lock()
        try {
            instrumentation.runOnMainSync { viewModel.createSharedBackup { first.complete(it) } }
            withTimeout(5_000) {
                while (sharedDirectory().listFiles().orEmpty().none { it.extension == "tmp" }) delay(10)
            }
            instrumentation.runOnMainSync { viewModel.createSharedBackup { second.complete(it) } }
            assertFalse(first.isCompleted)
            assertFalse(second.isCompleted)
        } finally {
            mutex.unlock()
        }

        val uris = withTimeout(5_000) { listOf(first.await(), second.await()) }
        assertNotEquals(uris[0], uris[1])
        uris.forEachIndexed { index, uri ->
            val displayName = requireNotNull(
                application.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null),
            ).use { cursor ->
                check(cursor.moveToFirst())
                cursor.getString(0)
            }
            assertTrue(displayName.startsWith("CodaCue-Backup-") && displayName.endsWith(".zip"))
            val restored = LibraryRepository(File(root, "shared-restore-$index"))
            requireNotNull(application.contentResolver.openInputStream(uri)).use { restored.restoreBackup(it) }
            assertEquals(score.id, restored.load().scores.single().id)
            assertEquals(original, restored.loadAnnotations(score.id))
        }
        assertTrue(sharedDirectory().listFiles().orEmpty().none { it.extension == "tmp" })
    }

    @Test
    fun shareCacheKeepsThreeRecentArchivesAndRemovesAbandonedTemporaryFiles() = runBlocking {
        val directory = sharedDirectory().apply { check(mkdirs()) }
        val now = System.currentTimeMillis()
        val recent = listOf(
            "SheetSet-Backup.zip",
            "SeliaLists-Backup-2.zip",
            "CodaCue-Backup-3.zip",
            "SeliaLists-Backup-4.zip",
        ).mapIndexed { index, name ->
            File(directory, name).apply {
                writeText("Old cached export")
                check(setLastModified(now - (index + 1) * 1_000L))
            }
        }
        val expired = File(directory, "SheetSet-Backup-expired.zip").apply {
            writeText("Expired cached export")
            check(setLastModified(now - 25L * 60L * 60L * 1_000L))
        }
        val abandoned = listOf(
            ".SheetSet-Backup.tmp",
            ".SeliaLists-Backup-abandoned.tmp",
            ".CodaCue-Backup-abandoned.tmp",
        ).map { name ->
            File(directory, name).apply { writeText("Interrupted export") }
        }
        val ready = CompletableDeferred<Uri>()
        instrumentation.runOnMainSync { viewModel.createSharedBackup { ready.complete(it) } }
        withTimeout(5_000) { ready.await() }

        assertEquals(3, directory.listFiles().orEmpty().count { it.extension == "zip" })
        assertTrue(recent.take(2).all(File::exists))
        assertTrue(recent.drop(2).none(File::exists))
        assertFalse(expired.exists())
        assertTrue(abandoned.none(File::exists))
    }

    private suspend fun awaitState(predicate: (LibraryUiState) -> Boolean): LibraryUiState =
        withTimeout(5_000) { viewModel.state.first(predicate) }

    private suspend fun openSetlist(scoreIds: List<String>) {
        instrumentation.runOnMainSync { viewModel.createSetlist("Set") }
        val setlistId = awaitState { !it.loading && it.catalog.setlists.size == 1 }.catalog.setlists.single().id
        instrumentation.runOnMainSync { viewModel.addScores(setlistId, scoreIds) }
        awaitState { !it.loading && it.catalog.setlists.single().scoreIds.size == scoreIds.size }
        instrumentation.runOnMainSync { viewModel.openSetlistScore(setlistId, 0) }
        awaitState { it.reader != null && !it.loading }
    }

    // The mutex serves waiters in order, so everything queued before this call has finished.
    private suspend fun awaitQueuedSaves() {
        withTimeout(5_000) { mutationMutex().lock() }
        mutationMutex().unlock()
    }

    private fun mutationMutex(): Mutex = SheetSetViewModel::class.java.getDeclaredField("libraryMutationMutex")
        .apply { isAccessible = true }.get(viewModel) as Mutex

    private fun annotationSaves() = SheetSetViewModel::class.java.getDeclaredField("annotationSaves")
        .apply { isAccessible = true }.get(viewModel) as AnnotationSaveCoordinator

    private fun readerOpenJob(): Job = SheetSetViewModel::class.java.getDeclaredField("readerOpenJob")
        .apply { isAccessible = true }.get(viewModel) as Job

    private fun repositoryMutex(): Mutex = LibraryRepository::class.java.getDeclaredField("mutex")
        .apply { isAccessible = true }.get(repository) as Mutex

    private fun sharedDirectory(): File = File(application.cacheDir, "shared-backups")

    private class IsolatedApplication(context: Context, private val root: File) : Application() {
        init {
            attachBaseContext(context)
        }

        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }

        override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("${root.name}-$name", mode)
    }

    private companion object {
        fun ink(id: String): InkAnnotation = InkAnnotation(
            id = id,
            kind = InkKind.PEN,
            width = 0.004f,
            points = listOf(NormalizedPoint(0.2f, 0.3f)),
        )
    }
}
