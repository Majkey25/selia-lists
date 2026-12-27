package cz.teply.sheetset

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import cz.teply.sheetset.ui.SelectionOrder
import cz.teply.sheetset.ui.SetlistDetail
import cz.teply.sheetset.ui.SheetSetActions
import cz.teply.sheetset.ui.SheetSetApp
import cz.teply.sheetset.ui.SheetSetTheme
import cz.teply.sheetset.ui.WindowLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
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
    fun saveConfirmationLeavesNavigationVisibleAndOpensTheSavedSetlist() {
        val saved = MutableSharedFlow<Setlist>(extraBufferCapacity = 1)
        val concert = Setlist("concert", "Winter concert", listOf(first.id))
        compose.setContent {
            SheetSetTheme {
                SheetSetApp(
                    LibraryUiState(catalog = LibraryCatalog(listOf(first), listOf(concert))),
                    SheetSetActions(setlistSaves = saved),
                )
            }
        }
        compose.waitUntil(5_000) { saved.subscriptionCount.value == 1 }
        compose.runOnIdle { assertTrue(saved.tryEmit(concert)) }
        val open = compose.onNodeWithText(context.getString(R.string.open_setlist)).assertIsDisplayed()
        val tab = compose.onNodeWithText(context.getString(R.string.tab_setlists)).assertIsDisplayed()
        assertTrue(open.fetchSemanticsNode().boundsInRoot.bottom <= tab.fetchSemanticsNode().boundsInRoot.top)
        open.performClick()
        compose.onNodeWithText(concert.name).assertIsDisplayed()
    }

    @Test
    fun saveConfirmationKeepsThePreviewPageControlsClearOnWideScreens() {
        val saved = MutableSharedFlow<Setlist>(extraBufferCapacity = 1)
        val concert = Setlist("concert", "Winter concert", listOf(first.id))
        compose.setContent {
            SheetSetTheme {
                SheetSetApp(
                    LibraryUiState(catalog = LibraryCatalog(listOf(first), listOf(concert))),
                    SheetSetActions(setlistSaves = saved),
                    windowLayout = WindowLayout.EXPANDED,
                )
            }
        }
        compose.waitUntil(5_000) { saved.subscriptionCount.value == 1 }
        compose.runOnIdle { assertTrue(saved.tryEmit(concert)) }
        val open = compose.onNodeWithText(context.getString(R.string.open_setlist)).assertIsDisplayed()
        val previous = compose.onNodeWithContentDescription(context.getString(R.string.previous)).assertIsDisplayed()
        assertTrue(open.fetchSemanticsNode().boundsInRoot.right <= previous.fetchSemanticsNode().boundsInRoot.left)
    }

    @Test
    fun jumpToPositionRejectsInvalidInputAndMovesOnlyTheChosenScore() {
        val scores = (1..20).map { first.copy(id = "s$it", title = "Piece $it") }
        val ids = scores.map { it.id }.toMutableStateList()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                SelectionOrder(
                    scores.associateBy { it.id }, ids, Modifier, enabled = true,
                    move = { from, to -> ids.add(to, ids.removeAt(from)) },
                    remove = {},
                )
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.move_score, scores.first().title)).performClick()
        val action = context.getString(R.string.move_score_action)
        compose.onNode(hasSetTextAction()).performTextReplacement("21")
        compose.onNodeWithText(action).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("20")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(action).performClick()
        compose.onNodeWithText(scores.first().title).assertIsDisplayed()
        compose.runOnIdle { assertEquals(scores.drop(1).map { it.id } + scores.first().id, ids.toList()) }
    }

    @Test
    fun phoneReordersHiddenMatchesAndKeepsNameAfterFailure() {
        val attempts = mutableListOf<String>()
        val failed = mutableStateOf<String?>(null)
        val searching = mutableStateOf(false)
        var saved: Pair<String, List<String>>? = null
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                LibraryScreen(
                    scores = listOf(first, second),
                    onOpen = { _, _ -> },
                    onOpenBookmark = { _, _, _ -> },
                    onRename = { _, _ -> },
                    onDelete = {},
                    onLabels = { _, _ -> },
                    searching = searching.value,
                    onSearchingChange = { searching.value = it },
                    failedSelection = failed.value,
                    onCreateWithScores = { name, ids, request ->
                        attempts += request.id
                        saved = name to ids
                    },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.select)).performClick()
        compose.onNodeWithText(second.title).performClick()
        compose.onNodeWithText(first.title).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.search_pdfs)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("solo")
        compose.onNodeWithText(context.getString(R.string.edit_order)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.move_up) + " · " + first.title).performClick()
        compose.onNodeWithText(context.getString(R.string.add_to_setlist)).performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Encore")
        compose.onNodeWithText(context.getString(R.string.save)).performClick()
        compose.runOnIdle {
            assertEquals("Encore" to listOf(first.id, second.id), saved)
            failed.value = attempts.single()
            saved = null
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Encore").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.save)).performClick()
        compose.runOnIdle {
            assertEquals("Encore" to listOf(first.id, second.id), saved)
            assertEquals(2, attempts.size)
            assertEquals(attempts.first(), attempts.last())
        }
    }

    @Test
    fun closingAnExpiredLibraryDraftClearsScoresHiddenBySearch() {
        var history = emptyList<String>()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                val receipts = remember { history }
                SheetSetApp(
                    LibraryUiState(catalog = LibraryCatalog(listOf(first, second), selectionReceipts = receipts)),
                    SheetSetActions(),
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.select)).performClick()
        compose.onNodeWithText(first.title).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.search_pdfs)).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("solo")
        compose.onNodeWithText(context.getString(R.string.add_to_setlist_count, 1)).performClick()
        compose.runOnIdle { history = List(32) { "later-$it" } }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(context.getString(R.string.selection_expired)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.close)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.cancel_selection)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.add_to_setlist_count, 1)).assertDoesNotExist()
    }

    @Test
    fun aConfirmedAppendCannotSilentlyConsumeANewEncoreAfterRestore() {
        reopenAfterRestore(expired = false)
    }

    @Test
    fun aRestoredSelectionCannotAppendAgainOnceItsReceiptsExpire() {
        reopenAfterRestore(expired = true)
    }

    private fun reopenAfterRestore(expired: Boolean) {
        var history = emptyList<String>()
        val attempts = mutableListOf<String>()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                SetlistDetail(
                    setlist = Setlist("set", "Rehearsal"),
                    scores = listOf(first),
                    actions = SheetSetActions(appendSelection = { _, _, request -> attempts += request.id }),
                    selectionReceipts = remember { history },
                    busy = false,
                    onBack = {},
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.add_pdfs)).performClick()
        compose.onNodeWithText(first.title).performClick()
        compose.onNodeWithText(context.getString(R.string.add)).performClick()
        // The commit completes after Android saves state but before the new screen first draws.
        compose.runOnIdle { history = if (expired) List(32) { "later-$it" } else listOf(attempts.single()) }
        restoration.emulateSavedInstanceStateRestore()
        if (expired) {
            compose.onNodeWithText(context.getString(R.string.selection_expired)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.close)).performClick()
        }
        compose.runOnIdle { assertEquals(1, attempts.size) }

        compose.onNodeWithText(context.getString(R.string.add_pdfs)).performClick()
        compose.onNodeWithText(context.getString(R.string.add)).assertIsNotEnabled()
        compose.onNodeWithText(first.title).performClick()
        compose.onNodeWithText(context.getString(R.string.add)).performClick()
        compose.runOnIdle { assertEquals(2, attempts.distinct().size) }
    }

    @Test
    fun resumeAndAppendToAnExistingSetlistUseTheRightScore() {
        val recent = second.copy(lastViewedAtEpochMs = 100L)
        val setlist = Setlist("set", "Rehearsal", listOf(first.id, recent.id))
        var submissions = 0
        var opened: Score? = null
        var appended: Pair<String, List<String>>? = null
        var requestId: String? = null
        val savedId = mutableStateOf<String?>(null)
        compose.setContent {
            SheetSetTheme {
                SheetSetApp(
                    LibraryUiState(
                        catalog = LibraryCatalog(
                            listOf(first, recent),
                            listOf(setlist),
                            listOfNotNull(savedId.value, "other-window"),
                        ),
                    ),
                    SheetSetActions(
                        openScore = { score, _ -> opened = score },
                        appendSelection = { id, ids, request ->
                            submissions++
                            appended = id to ids
                            requestId = request.id
                        },
                    ),
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.resume_score, recent.title)).performClick()
        compose.runOnIdle { assertEquals(recent, opened) }
        compose.onNodeWithText(context.getString(R.string.select)).performClick()
        compose.onNodeWithText(context.getString(R.string.add_score)).assertDoesNotExist()
        compose.onNodeWithText(recent.title).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.add_to_setlist_count, 1)).performClick()
        compose.onNodeWithText(context.getString(R.string.already_in_setlist, 1)).assertIsDisplayed()
        val tap = requireNotNull(compose.onNodeWithText(setlist.name).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { tap(); tap() }
        compose.runOnIdle {
            assertEquals(1, submissions)
            assertEquals(setlist.id to listOf(recent.id), appended)
        }
        val selected = context.getString(R.string.add_to_setlist_count, 1)
        compose.onNodeWithText(selected).assertIsDisplayed()
        compose.runOnIdle { savedId.value = "unrelated" }
        compose.onNodeWithText(selected).assertIsDisplayed()
        compose.runOnIdle { savedId.value = requireNotNull(requestId) }
        compose.onNodeWithText(context.getString(R.string.select)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.add_score)).assertIsDisplayed()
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
        compose.onNodeWithText(context.getString(R.string.pdf_page, 3, 8), substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.open_bookmarks, second.title)).performClick()
        compose.onNodeWithText("Coda").performClick()

        compose.runOnIdle { assertEquals(Triple(second.id, 6, listOf(first.id, second.id)), opened) }
    }

    @Test
    fun setlistPickerKeepsTapOrderAcrossSearchesAndRestoration() {
        var added = emptyList<String>()
        var requestId: String? = null
        val savedId = mutableStateOf<String?>(null)
        val failed = mutableStateOf<String?>(null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SheetSetTheme {
                SetlistDetail(
                    setlist = Setlist("set", "Concert"),
                    scores = listOf(first, second),
                    actions = SheetSetActions(appendSelection = { _, ids, request ->
                        added = ids
                        requestId = request.id
                    }),
                    selectionReceipts = listOfNotNull(savedId.value, "other-window"),
                    failedSelection = failed.value,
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
        compose.runOnIdle { failed.value = "unrelated" }
        compose.onNodeWithText(context.getString(R.string.action_failed)).assertDoesNotExist()
        compose.runOnIdle {
            failed.value = requireNotNull(requestId)
            added = emptyList()
        }
        compose.onNodeWithText(context.getString(R.string.action_failed)).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(context.getString(R.string.add)).performClick()
        compose.runOnIdle {
            assertEquals(listOf(second.id, first.id), added)
            failed.value = null
            savedId.value = requireNotNull(requestId)
        }
        compose.onNode(isDialog()).assertDoesNotExist()
    }
}
