package cz.teply.sheetset

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import cz.teply.sheetset.data.Bookmark
import cz.teply.sheetset.data.LibraryCatalog
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.Setlist
import cz.teply.sheetset.ui.LibraryScreen
import cz.teply.sheetset.ui.SetlistDetail
import cz.teply.sheetset.ui.SheetSetActions
import cz.teply.sheetset.ui.SheetSetApp
import cz.teply.sheetset.ui.SheetSetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CatalogWorkflowTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val first = Score("a", "Overture", "a.pdf", 3, 10L, labels = listOf("Band"))
    private val second = Score(
        "b", "Finale", "b.pdf", 8, 20L,
        labels = listOf("Band", "Solo"),
        bookmarks = listOf(Bookmark("coda", "Coda", 6)),
        lastPageIndex = 2,
    )

    @Test
    fun createSetlistFromFilteredLibraryPreservesTapOrderAndIgnoresBookmarkDuplicates() {
        val restoration = StateRestorationTester(compose)
        var saved: Pair<String, List<String>>? = null
        restoration.setContent {
            SheetSetTheme {
                SheetSetApp(
                    LibraryUiState(catalog = LibraryCatalog(listOf(first, second))),
                    SheetSetActions(createSetlistWithScores = { name, ids, _ -> saved = name to ids }),
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.select)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.search_pdfs)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("coda")
        compose.onNodeWithText(second.title).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("band")
        compose.onNodeWithText(first.title).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(context.getString(R.string.add_to_setlist_count, 2)).performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
            .performTextReplacement("Night show")
        compose.onNodeWithText(context.getString(R.string.save)).performClick()
        compose.runOnIdle { assertEquals("Night show" to listOf(second.id, first.id), saved) }
    }

    @Test
    fun resumeAndAppendToAnExistingSetlistUseTheRightScore() {
        val recent = second.copy(lastViewedAtEpochMs = 100L)
        val setlist = Setlist("set", "Rehearsal", listOf(first.id))
        var opened: Score? = null
        var appended: Pair<String, List<String>>? = null
        var requestId: String? = null
        val savedId = mutableStateOf<String?>(null)
        compose.setContent {
            SheetSetTheme {
                SheetSetApp(
                    LibraryUiState(
                        catalog = LibraryCatalog(listOf(first, recent), listOf(setlist)),
                        savedSelectionId = savedId.value,
                    ),
                    SheetSetActions(
                        openScore = { score, _ -> opened = score },
                        appendSelection = { id, ids, request ->
                            appended = id to ids
                            requestId = request
                        },
                    ),
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.resume_score, recent.title)).performClick()
        compose.runOnIdle { assertEquals(recent, opened) }
        compose.onNodeWithText(context.getString(R.string.select)).performClick()
        compose.onNodeWithText(recent.title).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.add_to_setlist_count, 1)).performClick()
        compose.onNodeWithText(setlist.name).performClick()
        compose.runOnIdle { assertEquals(setlist.id to listOf(recent.id), appended) }
        val selected = context.getString(R.string.add_to_setlist_count, 1)
        compose.onNodeWithText(selected).assertIsDisplayed()
        compose.runOnIdle { savedId.value = "unrelated" }
        compose.onNodeWithText(selected).assertIsDisplayed()
        compose.runOnIdle { savedId.value = requireNotNull(requestId) }
        compose.onNodeWithText(context.getString(R.string.select)).assertIsDisplayed()
    }

    @Test
    fun libraryBookmarkOpensItsOwnPageWithTheFilteredScoreOrder() {
        var opened: Triple<String, Int, List<String>>? = null
        compose.setContent {
            SheetSetTheme {
                LibraryScreen(
                    scores = listOf(second, first, Score("c", "Duet", "c.pdf", 1, 15L)),
                    onOpen = { _, _ -> },
                    onOpenBookmark = { score, page, order -> opened = Triple(score.id, page, order) },
                    onRename = { _, _ -> },
                    onDelete = {},
                    onLabels = { _, _ -> },
                    searching = true,
                    onSearchingChange = {},
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextReplacement("band")
        compose.onNodeWithText(context.getString(R.string.pdf_page, 3, 8)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.open_bookmarks, second.title)).performClick()
        compose.onNodeWithText("Coda").performClick()

        compose.runOnIdle { assertEquals(Triple(second.id, 6, listOf(first.id, second.id)), opened) }
    }

    @Test
    fun setlistPickerKeepsTapOrderAcrossSearchesAndRestoration() {
        var added = emptyList<String>()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                SetlistDetail(
                    setlist = Setlist("set", "Concert"),
                    scores = listOf(first, second),
                    actions = SheetSetActions(addScores = { _, ids -> added = ids }),
                    busy = false,
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.add_pdfs)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("solo")
        compose.onNodeWithText(second.title).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("overture")
        compose.onNodeWithText(first.title).performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription(context.getString(R.string.clear_search)).performClick()
        compose.onNodeWithText(context.getString(R.string.add)).performClick()

        compose.runOnIdle { assertEquals(listOf(second.id, first.id), added) }
    }
}
