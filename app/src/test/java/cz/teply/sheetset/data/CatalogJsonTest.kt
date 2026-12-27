package cz.teply.sheetset.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONArray

class CatalogJsonTest {
    @Test
    fun `selection receipts support old catalogs and retain a bounded history`() {
        val old = JSONObject(CatalogJson.encode(LibraryCatalog()))
        old.remove("selectionReceipts")
        assertEquals(emptyList<String>(), CatalogJson.decode(old.toString()).selectionReceipts)
        old.put("lastSelectionId", "old")
        var saved = CatalogJson.decode(old.toString())
        assertEquals(listOf("old"), saved.selectionReceipts)
        repeat(40) { saved = saved.recordSelection("request-$it") }
        val restored = CatalogJson.decode(CatalogJson.encode(saved))
        assertEquals((8..39).map { "request-$it" }, restored.selectionReceipts)
    }

    @Test
    fun `a retry stays verifiable only while the original receipt window survives`() {
        val first = SelectionRequest("first", null)
        val older = SelectionRequest("second", "initial")
        var saved = LibraryCatalog().recordSelection("initial")
        repeat(30) { saved = saved.recordSelection("other-$it") }
        first.requireHistory(saved.selectionReceipts)
        saved = saved.recordSelection("next")
        older.requireHistory(saved.selectionReceipts)
        assertThrows(IllegalArgumentException::class.java) { first.requireHistory(saved.selectionReceipts) }
        val reopened = CatalogJson.decode(CatalogJson.encode(saved.recordSelection("latest")))
        assertThrows(IllegalArgumentException::class.java) { older.requireHistory(reopened.selectionReceipts) }
        SelectionRequest("new", "latest").requireHistory(reopened.selectionReceipts)
    }

    @Test
    fun `oversized setlist JSON is rejected without dropping duplicate occurrences`() {
        val score = Score("s", "Song", "s.pdf", 1, 0L)
        val catalog = LibraryCatalog(
            scores = listOf(score),
            setlists = listOf(Setlist("set", "Show", List(MAX_SETLIST_ENTRIES) { score.id })),
        )
        assertEquals(catalog, CatalogJson.decode(CatalogJson.encode(catalog)))
        val raw = JSONObject(CatalogJson.encode(catalog))
        raw.getJSONArray("setlists").getJSONObject(0).getJSONArray("scoreIds").put(score.id)
        assertThrows(IllegalArgumentException::class.java) { CatalogJson.decode(raw.toString()) }
        assertThrows(IllegalArgumentException::class.java) { catalog.addScoreToSetlist("set", score.id) }
        assertEquals(MAX_SETLIST_ENTRIES, catalog.setlists.single().scoreIds.size)
    }

    @Test
    fun `total occurrence budget applies to decode and catalog mutations`() {
        val score = Score("s", "Song", "s.pdf", 1, 0L)
        val catalog = LibraryCatalog(
            scores = listOf(score),
            setlists = List(10) { index ->
                Setlist("set-$index", "Show", List(MAX_SETLIST_ENTRIES) { score.id })
            } + Setlist("empty", "Empty"),
        )
        assertEquals(catalog, CatalogJson.decode(CatalogJson.encode(catalog)))
        val raw = JSONObject(CatalogJson.encode(catalog))
        raw.getJSONArray("setlists").getJSONObject(10).put("scoreIds", JSONArray(listOf(score.id)))
        assertThrows(IllegalArgumentException::class.java) { CatalogJson.decode(raw.toString()) }
        assertThrows(IllegalArgumentException::class.java) { catalog.addScoreToSetlist("empty", score.id) }
    }

    @Test
    fun `literal catalog JSON is decoded`() {
        val json = """
            {
              "version": 1,
              "scores": [{
                "id": "score-1",
                "title": "Etude",
                "fileName": "score-1.pdf",
                "pageCount": 3,
                "importedAtEpochMs": 42
              }],
              "setlists": [{
                "id": "set-1",
                "name": "Concert",
                "scoreIds": ["score-1"]
              }]
            }
        """.trimIndent()

        assertEquals(
            LibraryCatalog(
                scores = listOf(Score("score-1", "Etude", "score-1.pdf", 3, 42L)),
                setlists = listOf(Setlist("set-1", "Concert", listOf("score-1"))),
            ),
            CatalogJson.decode(json),
        )
    }

    @Test
    fun `catalog survives JSON round trip`() {
        val catalog = LibraryCatalog(
            scores = listOf(Score("score-1", "Song", "score-1.pdf", 2, 7L)),
            setlists = listOf(Setlist("set-1", "Show", listOf("score-1", "score-1"))),
        )

        assertEquals(catalog, CatalogJson.decode(CatalogJson.encode(catalog)))
    }

    @Test
    fun `catalog version must be a JSON number`() {
        for (version in listOf("null", "true", "\"2\"")) {
            assertThrows(IllegalArgumentException::class.java) {
                CatalogJson.decode("""{"version":$version,"scores":[],"setlists":[]}""")
            }
        }
    }

    @Test
    fun `catalog integer fields reject fractions and wrapped values`() {
        val catalog = LibraryCatalog(scores = listOf(
            Score(
                "score-1", "Song", "score-1.pdf", 3, 7L,
                bookmarks = listOf(Bookmark("bookmark-1", "Chorus", 1)),
                lastPageIndex = 2,
                lastPagePart = 1,
            ),
        ))
        val json = JSONObject(CatalogJson.encode(catalog))
        val score = json.getJSONArray("scores").getJSONObject(0)
        val bookmark = score.getJSONArray("bookmarks").getJSONObject(0)
        val fields = listOf(
            json to "version",
            score to "pageCount",
            score to "lastPageIndex",
            score to "lastPagePart",
            bookmark to "pageIndex",
        )

        assertEquals(catalog, CatalogJson.decode(json.toString()))
        fields.forEach { (target, key) ->
            val original = target.getLong(key)
            listOf<Number>(original + 0.5, original + 4_294_967_296L).forEach { invalid ->
                target.put(key, invalid)
                assertThrows("$key=$invalid", IllegalArgumentException::class.java) {
                    CatalogJson.decode(json.toString())
                }
            }
            target.put(key, original)
        }
    }

    @Test
    fun `catalog timestamps reject negative fractions and preserve maximum long`() {
        val catalog = LibraryCatalog(
            scores = listOf(Score(
                "score-1", "Song", "score-1.pdf", 1, Long.MAX_VALUE,
                lastViewedAtEpochMs = Long.MAX_VALUE,
            )),
            setlists = listOf(Setlist("set-1", "Show", createdAtEpochMs = Long.MAX_VALUE)),
        )
        val json = JSONObject(CatalogJson.encode(catalog))
        val score = json.getJSONArray("scores").getJSONObject(0)
        val setlist = json.getJSONArray("setlists").getJSONObject(0)

        assertEquals(catalog, CatalogJson.decode(json.toString()))
        listOf(
            score to "importedAtEpochMs",
            score to "lastViewedAtEpochMs",
            setlist to "createdAtEpochMs",
        ).forEach { (target, key) ->
            target.put(key, -0.5)
            assertThrows(key, IllegalArgumentException::class.java) {
                CatalogJson.decode(json.toString())
            }
            target.put(key, Long.MAX_VALUE)
        }
    }

    @Test
    fun `legacy labels truncated at whitespace are recovered`() {
        val label = "a".repeat(MAX_LABEL_LENGTH - 1)
        val labels = listOf("$label ", label, "Band")
        val score = Score("score-1", "Song", "score-1.pdf", 1, 1L, labels = labels)
        val setlist = Setlist("set-1", "Show", labels = labels)

        val decoded = CatalogJson.decode(CatalogJson.encode(LibraryCatalog(listOf(score), listOf(setlist))))

        assertEquals(listOf(label, "Band"), decoded.scores.single().labels)
        assertEquals(listOf(label, "Band"), decoded.setlists.single().labels)
        assertEquals(decoded, CatalogJson.decode(CatalogJson.encode(decoded)))
    }

    @Test
    fun `legacy label recovery preserves validation of malformed labels`() {
        val score = Score("score-1", "Song", "score-1.pdf", 1, 1L)
        val setlist = Setlist("set-1", "Show")
        val legacyLabel = "a".repeat(MAX_LABEL_LENGTH - 1) + " "
        val invalidLabels = listOf(
            listOf(""),
            listOf(" leading"),
            listOf("trailing "),
            listOf("a".repeat(MAX_LABEL_LENGTH) + " "),
            listOf("a".repeat(MAX_LABEL_LENGTH + 1)),
            listOf(" ".repeat(MAX_LABEL_LENGTH)),
            listOf(" " + "a".repeat(MAX_LABEL_LENGTH - 2) + " "),
            listOf("duplicate", "duplicate"),
            listOf(legacyLabel, legacyLabel),
            listOf(legacyLabel, " leading"),
            (1..(MAX_LABELS + 1)).map { "Label $it" },
        )

        invalidLabels.forEach { labels ->
            val catalogs = listOf(
                LibraryCatalog(scores = listOf(score.copy(labels = labels))),
                LibraryCatalog(setlists = listOf(setlist.copy(labels = labels))),
            )
            catalogs.forEach { catalog ->
                assertThrows(IllegalArgumentException::class.java) {
                    CatalogJson.decode(CatalogJson.encode(catalog))
                }
            }
        }
    }

    @Test
    fun `scores cannot share a PDF file`() {
        val first = Score("score-1", "First", "shared.pdf", 1, 1L)
        val second = first.copy(id = "score-2", title = "Second")

        assertThrows(IllegalArgumentException::class.java) {
            CatalogJson.decode(CatalogJson.encode(LibraryCatalog(scores = listOf(first, second))))
        }
    }

    @Test
    fun `score IDs must be safe annotation file names`() {
        listOf("", " ", "bad_id", "bad/id", "bad\\id", "..", "žluťoučký").forEach { id ->
            val score = Score(id, "Song", "score-1.pdf", 1, 1L)

            assertThrows(IllegalArgumentException::class.java) {
                CatalogJson.decode(CatalogJson.encode(LibraryCatalog(scores = listOf(score))))
            }
        }
    }

    @Test
    fun `version two metadata survives literal JSON decode`() {
        val json = """
            {
              "version": 2,
              "scores": [{
                "id": "score-1",
                "title": "Etude",
                "fileName": "score-1.pdf",
                "pageCount": 4,
                "importedAtEpochMs": 42,
                "labels": ["Band", "Encore"],
                "bookmarks": [{"id":"bookmark-1","title":"Chorus","pageIndex":2}],
                "lastPageIndex": 3,
                "lastPagePart": 1,
                "lastViewedAtEpochMs": 99
              }],
              "setlists": [{
                "id": "set-1",
                "name": "Concert",
                "scoreIds": ["score-1"],
                "labels": ["Saturday"],
                "createdAtEpochMs": 77
              }]
            }
        """.trimIndent()

        assertEquals(
            LibraryCatalog(
                scores = listOf(
                    Score(
                        id = "score-1",
                        title = "Etude",
                        fileName = "score-1.pdf",
                        pageCount = 4,
                        importedAtEpochMs = 42L,
                        labels = listOf("Band", "Encore"),
                        bookmarks = listOf(Bookmark("bookmark-1", "Chorus", 2)),
                        lastPageIndex = 3,
                        lastPagePart = 1,
                        lastViewedAtEpochMs = 99L,
                    ),
                ),
                setlists = listOf(
                    Setlist(
                        id = "set-1",
                        name = "Concert",
                        scoreIds = listOf("score-1"),
                        labels = listOf("Saturday"),
                        createdAtEpochMs = 77L,
                    ),
                ),
            ),
            CatalogJson.decode(json),
        )
    }
}
