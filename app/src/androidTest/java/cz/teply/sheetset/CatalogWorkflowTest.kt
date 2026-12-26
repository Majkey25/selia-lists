package cz.teply.sheetset

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import cz.teply.sheetset.data.Bookmark
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.Setlist
import cz.teply.sheetset.ui.LibraryScreen
import cz.teply.sheetset.ui.SetlistDetail
import cz.teply.sheetset.ui.SheetSetActions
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
