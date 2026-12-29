package cz.teply.sheetset.data

import android.content.Context
import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import cz.teply.sheetset.pdf.AnnotationColor
import cz.teply.sheetset.pdf.AnnotationEditorSettings
import cz.teply.sheetset.pdf.AnnotationJson
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.pdf.NormalizedPoint
import cz.teply.sheetset.pdf.NormalizedRect
import cz.teply.sheetset.pdf.PageCrops
import cz.teply.sheetset.pdf.PlainTextAnnotation
import cz.teply.sheetset.pdf.TextBoxAnnotation
import cz.teply.sheetset.pdf.MAX_TEXT_LENGTH
import cz.teply.sheetset.pdf.SymbolAnnotation
import cz.teply.sheetset.settings.AppSettings
import cz.teply.sheetset.settings.AnnotationTextSize
import cz.teply.sheetset.settings.DEFAULT_CUSTOM_ACCENT_RGB
import cz.teply.sheetset.settings.DEFAULT_PDF_ZOOM_PERCENT
import cz.teply.sheetset.settings.PageFit
import cz.teply.sheetset.settings.ReaderLayout
import cz.teply.sheetset.settings.ThemeMode
import cz.teply.sheetset.settings.ThemePalette
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class LibraryBackupTest {
    private lateinit var sourceRoot: File
    private lateinit var restoreRoot: File

    @Before
    fun setUp() {
        val cache = ApplicationProvider.getApplicationContext<Context>().cacheDir
        sourceRoot = File(cache, "backup-source-${UUID.randomUUID()}")
        restoreRoot = File(cache, "backup-restore-${UUID.randomUUID()}")
    }

    @After
    fun tearDown() {
        sourceRoot.deleteRecursively()
        restoreRoot.deleteRecursively()
        File(restoreRoot.parentFile, ".${restoreRoot.name}-previous").deleteRecursively()
        File(restoreRoot.parentFile, ".${restoreRoot.name}-restore").deleteRecursively()
    }

    @Test
    fun oversizedSetlistOrAnnotationWorkCannotReplaceExistingLibrary() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        val pdf = createPdf(pages = 1)
        try {
            val score = repository.importPdf(
                PdfImport("Existing.pdf", "application/pdf", pdf.length(), pdf::inputStream),
            )
            repository.createSetlist("Original")
            val before = repository.load()
            val catalog = JSONObject(CatalogJson.encode(before))
            catalog.getJSONArray("setlists").getJSONObject(0).put(
                "scoreIds", JSONArray(List(MAX_SETLIST_ENTRIES + 1) { score.id }),
            )
            val annotations = JSONObject(AnnotationJson.encode(DocumentAnnotations(mapOf(
                0 to listOf(TextBoxAnnotation(
                    "text", NormalizedRect(0.1f, 0.1f, 0.5f, 0.3f),
                    "a".repeat(MAX_TEXT_LENGTH), AnnotationTextSize.MEDIUM,
                )),
            ))))
            val text = annotations.getJSONObject("pages").getJSONArray("0").getJSONObject(0)
            annotations.getJSONObject("pages").put("0", JSONArray().apply {
                repeat(16) { index -> put(JSONObject(text.toString()).put("id", "text-$index")) }
            })
            val archive = ByteArrayOutputStream()
            repository.createBackup(archive, AppSettings(), null)
            mapOf(
                "catalog.json" to catalog.toString(),
                "annotations/${score.id}.json" to annotations.toString(),
            ).forEach { (path, payload) ->
                val malicious = ByteArrayOutputStream()
                ZipOutputStream(malicious).use { zip ->
                    var replaced = false
                    ZipInputStream(ByteArrayInputStream(archive.toByteArray())).use { input ->
                        while (true) {
                            val entry = input.nextEntry ?: break
                            zip.putNextEntry(ZipEntry(entry.name))
                            if (entry.name == path) {
                                zip.write(payload.toByteArray(Charsets.UTF_8))
                                replaced = true
                            } else {
                                input.copyTo(zip)
                            }
                            zip.closeEntry()
                        }
                    }
                    if (!replaced) {
                        zip.putNextEntry(ZipEntry(path))
                        zip.write(payload.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                }
                assertThrows(BackupException::class.java) {
                    runBlocking { repository.restoreBackup(ByteArrayInputStream(malicious.toByteArray())) }
                }
                assertEquals(before, repository.load())
                assertEquals(1, validatePdfFile(repository.pdfFile(score)))
            }
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun backupRestoresLibraryAnnotationsAndPreferences() {
        runBlocking {
            val source = LibraryRepository(sourceRoot)
            val pdf = createPdf(pages = 2)
            val score = source.importPdf(
                PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream),
            )
            val setlist = source.createSetlist("Show")
            source.addScoreToSetlist(setlist.id, score.id)
            val annotations = DocumentAnnotations(
                mapOf(
                    score.pageCount - 1 to listOf(
                        SymbolAnnotation(
                            id = "symbol",
                            symbolId = "sharp",
                            center = NormalizedPoint(0.2f, 0.3f),
                            size = 0.08f,
                            rotationDegrees = 15f,
                            color = AnnotationColor.RED,
                            opacity = 180,
                        ),
                        PlainTextAnnotation(
                            id = "plain-text",
                            bounds = NormalizedRect(0.4f, 0.6f, 0.7f, 0.7f),
                            text = "Rehearsal",
                            fontSize = 0.04f,
                            rotationDegrees = 25f,
                        ),
                    ),
                ),
            )
            source.saveAnnotations(score.id, annotations)
            val expectedEditor = AnnotationEditorSettings.defaults().copy(
                palmRejection = true,
                quickColors = listOf(AnnotationColor.RED, AnnotationColor.BLUE),
            )
            val settings = AppSettings(
                pageFit = PageFit.WIDTH,
                defaultZoomPercent = 165,
                pageTurnTaps = false,
                readerLayout = ReaderLayout.HALF,
                themeMode = ThemeMode.SYSTEM,
                themePalette = ThemePalette.CUSTOM,
                customAccentRgb = 0x225588,
                editor = expectedEditor,
            )
            val archive = ByteArrayOutputStream()
            source.createBackup(archive, settings, "cs")
            ZipInputStream(ByteArrayInputStream(archive.toByteArray())).use { zip ->
                check(generateSequence { zip.nextEntry }.any { it.name == "manifest.json" })
                val exportedSettings = JSONObject(zip.readBytes().toString(Charsets.UTF_8)).getJSONObject("settings")
                assertEquals("LIGHT", exportedSettings.getString("themeMode"))
                assertTrue(exportedSettings.getBoolean("followSystemTheme"))
                assertEquals(0x225588, exportedSettings.getInt("customAccentRgb"))
            }

            val restored = LibraryRepository(restoreRoot)
            val metadata = requireNotNull(
                restored.restoreBackup(ByteArrayInputStream(archive.toByteArray())),
            )

            assertEquals(source.load(), restored.load())
            assertEquals(annotations, restored.loadAnnotations(score.id))
            assertEquals(expectedEditor, metadata.settings.editor)
            assertEquals(settings, metadata.settings)
            assertEquals("cs", metadata.languageTag)
            assertEquals(score.pageCount, restored.load().scores.single().pageCount)
            pdf.delete()
        }
    }

    @Test
    fun backupRejectsAnnotationsBeyondLastPdfPageBeforeWriting() = runBlocking {
        val repository = LibraryRepository(sourceRoot)
        val pdf = createPdf(pages = 2)
        try {
            val score = repository.importPdf(PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            repository.saveAnnotations(score.id, DocumentAnnotations(mapOf(score.pageCount to listOf(SymbolAnnotation(
                "symbol", "sharp", NormalizedPoint(0.2f, 0.3f), 0.08f, 15f, AnnotationColor.RED, 180,
            )))))
            val archive = ByteArrayOutputStream()

            assertThrows(BackupException::class.java) {
                runBlocking { repository.createBackup(archive, AppSettings(), null) }
            }

            assertEquals(0, archive.size())
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun annotationsBeyondLastPdfPageCannotReplaceExistingLibrary() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        val source = LibraryRepository(sourceRoot)
        val pdf = createPdf(pages = 2)
        try {
            val existing = repository.importPdf(PdfImport("Keep.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            val annotations = DocumentAnnotations(mapOf(0 to listOf(SymbolAnnotation(
                "symbol", "sharp", NormalizedPoint(0.2f, 0.3f), 0.08f, 15f, AnnotationColor.RED, 180,
            ))))
            repository.saveAnnotations(existing.id, annotations)
            repository.createSetlist("Keep")
            val original = repository.load()
            val incoming = source.importPdf(PdfImport("Incoming.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            val validArchive = ByteArrayOutputStream()
            source.createBackup(validArchive, AppSettings(), null)
            val archive = ByteArrayOutputStream().also { output ->
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry("annotations/${incoming.id}.json"))
                    val invalidAnnotations = DocumentAnnotations(mapOf(incoming.pageCount to annotations.pages.getValue(0)))
                    zip.write(AnnotationJson.encode(invalidAnnotations).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    ZipInputStream(ByteArrayInputStream(validArchive.toByteArray())).use { input ->
                        while (true) {
                            val entry = input.nextEntry ?: break
                            zip.putNextEntry(ZipEntry(entry.name))
                            input.copyTo(zip)
                            zip.closeEntry()
                        }
                    }
                }
            }

            assertThrows(BackupException::class.java) {
                runBlocking { repository.restoreBackup(ByteArrayInputStream(archive.toByteArray())) }
            }

            val reopened = LibraryRepository(restoreRoot)
            assertEquals(original, reopened.load())
            assertTrue(pdf.readBytes().contentEquals(reopened.pdfFile(existing).readBytes()))
            assertEquals(annotations, reopened.loadAnnotations(existing.id))
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun newerBackupFormatsLeaveExistingLibraryUntouched() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        repository.createSetlist("Keep")
        val original = repository.load()
        val source = LibraryRepository(sourceRoot)
        val pdf = createPdf(pages = 1)
        try {
            val score = source.importPdf(PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            val annotated = DocumentAnnotations(crops = PageCrops().withPage(0, NormalizedRect(0.1f, 0f, 0.8f, 1f)))
            source.saveAnnotations(score.id, annotated)
            val archive = ByteArrayOutputStream()
            source.createBackup(archive, AppSettings(), null)

            val newerBackups = listOf(
                rewriteBackupJson(archive.toByteArray(), "manifest.json") { it.put("version", 3) },
                rewriteBackupJson(archive.toByteArray(), "annotations/${score.id}.json") { it.put("version", 6) },
            )
            newerBackups.forEach { newerBackup ->
                assertThrows(NewerBackupVersionException::class.java) {
                    runBlocking { repository.restoreBackup(newerBackup.inputStream()) }
                }
                assertEquals(original, LibraryRepository(restoreRoot).load())
            }
            val badPage = rewriteBackupJson(archive.toByteArray(), "annotations/${score.id}.json") {
                it.getJSONObject("crops").put("1", it.getJSONArray("defaultCrop"))
            }
            assertThrows(BackupException::class.java) {
                runBlocking { repository.restoreBackup(badPage.inputStream()) }
            }
            assertEquals(original, LibraryRepository(restoreRoot).load())
            repository.restoreBackup(archive.toByteArray().inputStream())
            assertEquals(source.load(), LibraryRepository(restoreRoot).load())
            assertEquals(annotated, LibraryRepository(restoreRoot).loadAnnotations(score.id))
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun fractionalManifestVersionCannotReplaceExistingLibrary() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        repository.createSetlist("Keep")
        val original = repository.load()
        val validArchive = ByteArrayOutputStream()
        LibraryRepository(sourceRoot).createBackup(validArchive, AppSettings(), null)
        val archive = rewriteBackupJson(validArchive.toByteArray(), "manifest.json") { it.put("version", 2.5) }

        assertThrows(BackupException::class.java) {
            runBlocking { repository.restoreBackup(ByteArrayInputStream(archive)) }
        }

        assertEquals(original, LibraryRepository(restoreRoot).load())
    }

    @Test
    fun invalidDefaultZoomCannotReplaceExistingLibrary() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        repository.createSetlist("Keep")
        val original = repository.load()
        val validArchive = ByteArrayOutputStream()
        LibraryRepository(sourceRoot).createBackup(validArchive, AppSettings(), null)

        for (value in listOf(99, 501, 150.5, "150", JSONObject.NULL)) {
            val archive = rewriteBackupJson(validArchive.toByteArray(), "manifest.json") {
                it.getJSONObject("settings").put("defaultZoomPercent", value)
            }

            assertThrows(BackupException::class.java) {
                runBlocking { repository.restoreBackup(ByteArrayInputStream(archive)) }
            }
            assertEquals(original, LibraryRepository(restoreRoot).load())
        }
    }

    @Test
    fun invalidArchiveCannotReplaceExistingLibrary() {
        runBlocking {
            val repository = LibraryRepository(restoreRoot)
            val pdf = createPdf(pages = 1)
            val score = repository.importPdf(
                PdfImport("Existing.pdf", "application/pdf", pdf.length(), pdf::inputStream),
            )
            val malicious = ByteArrayOutputStream().also { output ->
                ZipOutputStream(output).use { zip ->
                    zip.putNextEntry(ZipEntry("../escape"))
                    zip.write(byteArrayOf(1))
                    zip.closeEntry()
                }
            }.toByteArray()

            assertThrows(BackupException::class.java) {
                runBlocking { repository.restoreBackup(ByteArrayInputStream(malicious)) }
            }

            assertEquals(listOf(score), repository.load().scores)
            assertFalse(File(restoreRoot.parentFile, "escape").exists())
            pdf.delete()
        }
    }

    @Test
    fun interruptedRestoreRecoversCatalogPdfAndAnnotationsBeforeWriting() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        val pdf = createPdf(pages = 1)
        try {
            val score = repository.importPdf(PdfImport("Saved.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            val annotations = DocumentAnnotations(mapOf(0 to listOf(SymbolAnnotation(
                "symbol", "sharp", NormalizedPoint(0.2f, 0.3f), 0.08f, 15f, AnnotationColor.RED, 180,
            ))))
            repository.saveAnnotations(score.id, annotations)
            val previous = File(restoreRoot.parentFile, ".${restoreRoot.name}-previous")
            val staging = File(restoreRoot.parentFile, ".${restoreRoot.name}-restore")
            assertTrue(staging.mkdirs())
            File(staging, "catalog.json").writeText("{")
            assertTrue(restoreRoot.renameTo(previous))

            val reopened = LibraryRepository(restoreRoot)
            reopened.createSetlist("After restart")

            assertEquals(listOf(score), reopened.load().scores)
            assertEquals("After restart", reopened.load().setlists.single().name)
            assertTrue(pdf.readBytes().contentEquals(reopened.pdfFile(score).readBytes()))
            assertEquals(annotations, reopened.loadAnnotations(score.id))
            assertFalse(previous.exists())
            assertFalse(staging.exists())
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun committedRestoreKeepsNewLibraryWhenPreviousStillExists() = runBlocking {
        LibraryRepository(restoreRoot).createSetlist("Old")
        val previous = File(restoreRoot.parentFile, ".${restoreRoot.name}-previous")
        assertTrue(restoreRoot.renameTo(previous))
        assertTrue(restoreRoot.mkdirs())
        val committed = LibraryCatalog(setlists = listOf(Setlist("new", "Restored")))
        File(restoreRoot, "catalog.json").writeText(CatalogJson.encode(committed))

        assertEquals(committed, LibraryRepository(restoreRoot).load())
        assertFalse(previous.exists())
    }

    @Test
    fun directoryPayloadCannotReplaceExistingLibrary() = runBlocking {
        val repository = LibraryRepository(restoreRoot)
        repository.createSetlist("Keep")
        val original = repository.load()
        val emptyBackup = ByteArrayOutputStream()
        LibraryRepository(sourceRoot).createBackup(emptyBackup, AppSettings(), null)
        val archive = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("scores/"))
                zip.write(1)
                zip.closeEntry()
                ZipInputStream(ByteArrayInputStream(emptyBackup.toByteArray())).use { input ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        zip.putNextEntry(ZipEntry(entry.name))
                        input.copyTo(zip)
                        zip.closeEntry()
                    }
                }
            }
        }

        val error = assertThrows(BackupException::class.java) {
            runBlocking { repository.restoreBackup(ByteArrayInputStream(archive.toByteArray())) }
        }

        assertEquals("Backup directory contains data", error.message)
        assertEquals(original, repository.load())
    }

    @Test
    fun backupRejectsOversizedLibraryBeforeWriting() = runBlocking {
        val repository = LibraryRepository(sourceRoot)
        val pdf = createPdf(pages = 1)
        try {
            repeat(5) {
                val score = repository.importPdf(PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream))
                // Sparse files exercise the total limit without allocating a GiB.
                RandomAccessFile(repository.pdfFile(score), "rw").use { it.setLength(220L * 1024L * 1024L) }
            }
            val archive = ByteArrayOutputStream()

            val error = assertThrows(BackupException::class.java) {
                runBlocking { repository.createBackup(archive, AppSettings(), null) }
            }

            assertEquals("Backup is too large", error.message)
            assertEquals(0, archive.size())
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun backupRejectsOversizedPdfAndAnnotationsBeforeWriting() = runBlocking {
        val repository = LibraryRepository(sourceRoot)
        val pdf = createPdf(pages = 1)
        try {
            val score = repository.importPdf(PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            repository.saveAnnotations(score.id, DocumentAnnotations())
            listOf(
                repository.pdfFile(score) to MAX_PDF_BYTES,
                File(sourceRoot, "annotations/${score.id}.json") to MAX_JSON_BYTES,
            ).forEach { (file, limit) ->
                val originalSize = file.length()
                RandomAccessFile(file, "rw").use { it.setLength(limit + 1) }
                val archive = ByteArrayOutputStream()

                val error = assertThrows(BackupException::class.java) {
                    runBlocking { repository.createBackup(archive, AppSettings(), null) }
                }

                assertEquals("Backup entry is too large", error.message)
                assertEquals(0, archive.size())
                RandomAccessFile(file, "rw").use { it.setLength(originalSize) }
            }
        } finally {
            pdf.delete()
        }
    }

    @Test
    fun backupRejectsTooManyEntriesBeforeWriting() {
        val scores = List(MAX_BACKUP_ENTRIES - 1) { index ->
            Score("score-$index", "Score", "score-$index.pdf", 1, 0)
        }
        val archive = ByteArrayOutputStream()

        val error = assertThrows(BackupException::class.java) {
            writeLibraryBackup(sourceRoot, LibraryCatalog(scores), archive, AppSettings(), null)
        }

        assertEquals("Backup has too many entries", error.message)
        assertEquals(0, archive.size())
    }

    @Test
    fun olderBackupsUseReaderDefaultsForMissingSettings() {
        runBlocking {
            val source = LibraryRepository(sourceRoot)
            val pdf = createPdf(pages = 1)
            source.importPdf(PdfImport("Score.pdf", "application/pdf", pdf.length(), pdf::inputStream))
            val archive = ByteArrayOutputStream()
            source.createBackup(
                archive,
                AppSettings(readerLayout = ReaderLayout.HALF, defaultZoomPercent = 165),
                null,
            )

            val repository = LibraryRepository(restoreRoot)
            val versionTwoWithoutZoom = rewriteBackupJson(archive.toByteArray(), "manifest.json") {
                it.getJSONObject("settings").remove("defaultZoomPercent")
            }
            val versionTwoSettings = requireNotNull(
                repository.restoreBackup(ByteArrayInputStream(versionTwoWithoutZoom)),
            ).settings
            assertEquals(DEFAULT_PDF_ZOOM_PERCENT, versionTwoSettings.defaultZoomPercent)
            assertEquals(ReaderLayout.HALF, versionTwoSettings.readerLayout)

            val versionOne = rewriteBackupJson(versionTwoWithoutZoom, "manifest.json") { manifest ->
                manifest.put("version", 1)
                val settings = manifest.getJSONObject("settings")
                settings.remove("readerLayout")
                settings.remove("editor")
                settings.remove("themeMode")
                settings.remove("followSystemTheme")
                settings.remove("themePalette")
                settings.remove("customAccentRgb")
            }
            val restored = repository.restoreBackup(ByteArrayInputStream(versionOne))

            val settings = requireNotNull(restored).settings
            assertEquals(ReaderLayout.SINGLE, settings.readerLayout)
            assertEquals(DEFAULT_PDF_ZOOM_PERCENT, settings.defaultZoomPercent)
            assertEquals(ThemeMode.LIGHT, settings.themeMode)
            assertEquals(ThemePalette.MONOCHROME, settings.themePalette)
            assertEquals(DEFAULT_CUSTOM_ACCENT_RGB, settings.customAccentRgb)
            assertEquals(AnnotationEditorSettings.defaults(), settings.editor)
            pdf.delete()
        }
    }

    private fun rewriteBackupJson(
        archive: ByteArray,
        entryName: String,
        edit: (JSONObject) -> Unit,
    ): ByteArray = ByteArrayOutputStream().also { output ->
        ZipInputStream(ByteArrayInputStream(archive)).use { input ->
            ZipOutputStream(output).use { zip ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    zip.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == entryName) {
                        val payload = JSONObject(input.readBytes().toString(Charsets.UTF_8))
                        edit(payload)
                        zip.write(payload.toString().toByteArray(Charsets.UTF_8))
                    } else {
                        input.copyTo(zip)
                    }
                    zip.closeEntry()
                    input.closeEntry()
                }
            }
        }
    }.toByteArray()

    private fun createPdf(pages: Int): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "backup-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            repeat(pages) { index ->
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(300, 400, index + 1).create(),
                )
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }
}
