package cz.teply.sheetset.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cz.teply.sheetset.MainActivity
import cz.teply.sheetset.settings.PageFit
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPageViewInputTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var source: File
    private lateinit var view: PdfPageView

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        source = createPdf(context)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity ->
            view = PdfPageView(activity)
            activity.setContentView(view)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity { view.showPage(source, 0) }
        awaitRenderedPage()
    }

    @After
    fun tearDown() {
        scenario.close()
        source.delete()
    }

    @Test
    fun penStrokeCommitsOnePresetStyledAnnotation() {
        val added = mutableListOf<PageAnnotation>()
        val settings = AnnotationEditorSettings.defaults()
        scenario.onActivity {
            view.editorSettings = settings
            view.activeDrawingPreset = settings.preset("pen-2")
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }

        drag(pagePoint(0.2f, 0.2f), pagePoint(0.8f, 0.8f))

        val stroke = added.single() as InkAnnotation
        assertEquals(AnnotationColor.BLUE, stroke.color)
        assertEquals(255, stroke.opacity)
        assertEquals(0.005f, stroke.width, 0.0001f)
    }

    @Test
    fun highlighterUsesReadableDefaultWidthAndOpacity() {
        val added = mutableListOf<PageAnnotation>()
        val settings = AnnotationEditorSettings.defaults()
        scenario.onActivity {
            view.editorSettings = settings
            view.activeDrawingPreset = settings.preset("highlighter")
            view.tool = ReaderTool.HIGHLIGHTER
            view.onAddAnnotation = added::add
        }

        drag(pagePoint(0.2f, 0.5f), pagePoint(0.8f, 0.5f))

        val stroke = added.single() as InkAnnotation
        assertEquals(InkKind.HIGHLIGHTER, stroke.kind)
        assertEquals(AnnotationColor.YELLOW, stroke.color)
        assertEquals(105, stroke.opacity)
        assertEquals(0.08f, stroke.width, 0.0001f)
    }

    @Test
    fun widestHighlighterStrokeCommitsWithoutCrashing() {
        val added = mutableListOf<PageAnnotation>()
        val settings = AnnotationEditorSettings.defaults()
        val highlighter = settings.preset("highlighter").copy(width = 6)
        scenario.onActivity {
            view.editorSettings = settings
            view.activeDrawingPreset = highlighter
            view.tool = ReaderTool.HIGHLIGHTER
            view.onAddAnnotation = added::add
        }

        drag(pagePoint(0.2f, 0.5f), pagePoint(0.8f, 0.5f))

        assertEquals(0.2f, (added.single() as InkAnnotation).width, 0.0001f)
    }

    @Test
    fun widestPenMatchesHighlighterMaximum() {
        val added = mutableListOf<PageAnnotation>()
        val settings = AnnotationEditorSettings.defaults()
        val pen = settings.preset("pen-1").copy(width = 6)
        scenario.onActivity {
            view.editorSettings = settings
            view.activeDrawingPreset = pen
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }

        drag(pagePoint(0.2f, 0.5f), pagePoint(0.8f, 0.5f))

        assertEquals(0.2f, (added.single() as InkAnnotation).width, 0.0001f)
    }

    @Test
    fun canceledStrokeCommitsNothing() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }

        drag(pagePoint(0.2f, 0.2f), pagePoint(0.8f, 0.8f), MotionEvent.ACTION_CANCEL)

        assertTrue(added.isEmpty())
    }

    @Test
    fun liftingOutsidePageCommitsLastValidStrokePoint() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val downTime = SystemClock.uptimeMillis()
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, pagePoint(0.2f, 0.2f))))
        send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, pagePoint(0.8f, 0.8f))))
        send(event(downTime, downTime + 20, MotionEvent.ACTION_UP, Pointer(0, FINGER, pagePoint(1.1f, 1.1f))))

        assertEquals(NormalizedPoint(0.8f, 0.8f), (added.single() as InkAnnotation).points.last())
    }

    @Test
    fun turnsToNearbyPagesAndScoresDrawInTheSameFrame() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val score = createPdf(context, secondPageColor = Color.RED)
        val nextScore = createPdf(context, secondPageColor = Color.GREEN)
        try {
            scenario.onActivity { view.showPage(score, 0, next = PdfPageTarget(score, 1)) }
            awaitIdle()
            scenario.onActivity {
                view.showPage(score, 1, previous = PdfPageTarget(score, 0), next = PdfPageTarget(nextScore, 1))
                assertEquals(Color.RED, drawCenterPixel())
                view.showPage(score, 0, next = PdfPageTarget(score, 1))
                assertEquals(PDF_COLOR.argb, drawCenterPixel())
                view.showPage(score, 1, previous = PdfPageTarget(score, 0), next = PdfPageTarget(nextScore, 1))
            }
            awaitIdle()
            scenario.onActivity {
                view.showPage(nextScore, 1, previous = PdfPageTarget(score, 1))
                assertEquals("Crossing into the next score must not wait", Color.GREEN, drawCenterPixel())
                view.showPage(source, 1)
                assertEquals("An unprepared page shows blank paper", Color.WHITE, drawCenterPixel())
            }
            awaitRenderedPage()
        } finally {
            score.delete()
            nextScore.delete()
        }
    }

    @Test
    fun loaderPreparesTheTurnedPageFirstAndKeepsWithinItsBudget() {
        val score = createPdf(
            ApplicationProvider.getApplicationContext(), secondPageColor = Color.RED, thirdPageColor = Color.GREEN,
        )
        val loader = PdfPageLoader(cacheBytes = 3 * 300 * 300 * 4L)
        fun request(file: File, index: Int) = PdfPageRequest(PdfSource(file), index, 300, 300, PageFit.PAGE, 1f)
        val loaded = mutableListOf<Int?>()
        val client = object : PdfPageLoader.Client {
            override var wantedPage: PdfPageRequest? = null
            override var shownPage: RenderedPdfPage? = null
            override var nearbyPages = emptyList<PdfPageRequest>()
            override val wantedDetail: PdfDetailRequest? = null
            override fun onPageLoaded(page: RenderedPdfPage?) {
                wantedPage = null
                shownPage = page
                loaded += page?.bitmap?.getPixel(150, 150)
            }
            override fun onDetailLoaded(request: PdfDetailRequest, bitmap: Bitmap?) = Unit
        }
        try {
            scenario.onActivity {
                loader.add(client)
                client.nearbyPages = listOf(request(score, 0), request(score, 2), request(source, 0))
                loader.update()
                // The musician turns while the first neighbor is still rendering.
                client.wantedPage = request(score, 1)
                loader.update()
            }
            awaitIdle(loader)
            scenario.onActivity {
                assertEquals(listOf<Int?>(Color.RED), loaded)
                assertFalse(requireNotNull(client.shownPage).bitmap.isRecycled)
                assertTrue("Both neighbors stay ready", loader.cached(request(score, 0)) != null)
                assertTrue("Both neighbors stay ready", loader.cached(request(score, 2)) != null)
                assertTrue("A page over the budget is skipped", loader.cached(request(source, 0)) == null)
                client.wantedPage = request(source, 0)
                loader.update()
            }
            awaitIdle(loader)
            scenario.onActivity {
                assertEquals(listOf<Int?>(Color.RED, PDF_COLOR.argb), loaded)
                assertTrue("The page turned away from makes room", loader.cached(request(score, 1)) == null)
                loader.preparesPages = false
                assertTrue("Only the shown page stays in the background", loader.cached(request(score, 0)) == null)
                assertFalse(requireNotNull(client.shownPage).bitmap.isRecycled)
            }
        } finally {
            scenario.onActivity {
                loader.remove(client)
                loader.close()
            }
            score.delete()
        }
    }

    @Test
    fun swipeDragsTheNextPageInAndSettlesOnIt() {
        val score = createPdf(ApplicationProvider.getApplicationContext(), secondPageColor = Color.RED)
        try {
            scenario.onActivity {
                view.onNextPage = { view.showPage(score, 1, previous = PdfPageTarget(score, 0)) }
                view.showPage(score, 0, next = PdfPageTarget(score, 1))
            }
            awaitIdle()
            val from = viewPoint(0.9f)
            val to = viewPoint(0.2f)
            val downTime = SystemClock.uptimeMillis()
            send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, from)))
            send(event(downTime, downTime + 20, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, to)))
            assertEquals("The shown page follows the finger", PDF_COLOR.argb, colorAt(0.15f))
            assertEquals("The next page follows it in", Color.RED, colorAt(0.8f))

            send(event(downTime, downTime + 40, MotionEvent.ACTION_UP, Pointer(0, FINGER, to)))
            awaitColorAt(0.01f, Color.RED)
            assertEquals(Color.RED, colorAt(0.99f))
        } finally {
            score.delete()
        }
    }

    @Test
    fun swipeWithoutATurnReturnsThePage() {
        awaitIdle()
        val downTime = SystemClock.uptimeMillis()
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, viewPoint(0.9f))))
        send(event(downTime, downTime + 20, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, viewPoint(0.2f))))
        assertEquals("Without a next page the edge resists", Color.rgb(18, 18, 18), colorAt(0.99f))
        send(event(downTime, downTime + 40, MotionEvent.ACTION_CANCEL, Pointer(0, FINGER, viewPoint(0.2f))))
        awaitColorAt(0.99f, PDF_COLOR.argb)
    }

    @Test
    fun zoomedPageGetsDetailForTheVisibleRegionAndDropsItAfterReset() {
        scenario.onActivity { view.showPage(source, 0, zoom = 5f) }
        awaitIdle()
        scenario.onActivity {
            val detail = requireNotNull(view.detailBitmap)
            assertEquals(view.width, detail.width)
            assertEquals(view.height, detail.height)
        }
        assertEquals(PDF_COLOR.argb, pageCenterColor())

        scenario.onActivity {
            view.showPage(source, 1, zoom = 5f)
            val late = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            view.onDetailLoaded(PdfDetailRequest(PdfSource(source), 0, 80, 80, 0, 0, 8, 8), late)
            assertTrue("Detail of the page turned away from is dropped", late.isRecycled)
            assertTrue(view.detailBitmap !== late)
        }
        awaitIdle()

        scenario.onActivity { view.showPage(source, 1, zoom = 1f) }
        awaitIdle()
        scenario.onActivity { assertTrue(view.detailBitmap == null) }
        assertEquals(PDF_COLOR.argb, pageCenterColor())
    }

    @Test
    fun batchedPenSamplesAllBecomePartOfTheStroke() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val downTime = SystemClock.uptimeMillis()
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, pagePoint(0.2f, 0.2f))))
        val batch = event(downTime, downTime + 4, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, pagePoint(0.4f, 0.3f)))
        for ((offset, point) in listOf(8L to pagePoint(0.5f, 0.6f), 12L to pagePoint(0.8f, 0.8f))) {
            batch.addBatch(downTime + offset, point.x, point.y, 1f, 1f, 0)
        }
        assertEquals(2, batch.historySize)
        send(batch)
        send(event(downTime, downTime + 16, MotionEvent.ACTION_UP, Pointer(0, FINGER, pagePoint(0.8f, 0.8f))))

        val points = (added.single() as InkAnnotation).points
        assertEquals(4, points.size)
        assertEquals(0.4f, points[1].x, 0.002f)
        assertEquals(0.6f, points[2].y, 0.002f)
    }

    @Test
    fun changingPageOrSourceClearsBitmapAndCancelsStroke() {
        val replacement = createPdf(ApplicationProvider.getApplicationContext())
        val added = mutableListOf<PageAnnotation>()
        try {
            for ((file, index) in listOf(source to 1, replacement to 1)) {
                val start = pagePoint(0.2f, 0.2f)
                val end = pagePoint(0.8f, 0.8f)
                val downTime = SystemClock.uptimeMillis()
                scenario.onActivity {
                    view.tool = ReaderTool.PEN
                    view.onAddAnnotation = added::add
                }
                send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, start)))
                send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, end)))
                scenario.onActivity {
                    view.showPage(file, index)
                    assertEquals(Color.WHITE, drawCenterPixel())
                    val up = event(downTime, downTime + 20, MotionEvent.ACTION_UP, Pointer(0, FINGER, end))
                    view.dispatchTouchEvent(up)
                    up.recycle()
                    assertTrue(added.isEmpty())
                }
                awaitRenderedPage()
                send(event(downTime, downTime + 30, MotionEvent.ACTION_UP, Pointer(0, FINGER, end)))
                assertTrue(added.isEmpty())
            }
        } finally {
            replacement.delete()
        }
    }

    @Test
    fun pageChangeCancelsViewGestureUntilNextDown() {
        val tallSource = createPdf(ApplicationProvider.getApplicationContext(), pageHeight = 1_200)
        var nextCount = 0
        try {
            scenario.onActivity {
                view.layout(0, 0, 300, 300)
                view.pageFit = PageFit.WIDTH
                view.onNextPage = { nextCount++ }
                view.showPage(tallSource, 0)
            }
            awaitRenderedPage()
            val point = Point(250f, 150f)
            val downTime = SystemClock.uptimeMillis()
            send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, point)))
            scenario.onActivity { view.showPage(tallSource, 1) }
            awaitRenderedPage()
            val before = viewport()
            assertTrue(before.panY > 0f)

            send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, point.copy(y = 50f))))
            assertEquals(before, viewport())
            send(event(downTime, downTime + 20, MotionEvent.ACTION_UP, Pointer(0, FINGER, point)))
            assertEquals(0, nextCount)

            tap(point)
            assertEquals(1, nextCount)
        } finally {
            tallSource.delete()
        }
    }

    @Test
    fun widthFitSwipeTurnsInBothDirectionsDespiteFractionalOverflow() {
        var nextCount = 0
        var previousCount = 0
        scenario.onActivity {
            view.layout(0, 0, 641, 800)
            view.pageFit = PageFit.WIDTH
            view.pageTurnTaps = false
            view.onNextPage = { nextCount++ }
            view.onPreviousPage = { previousCount++ }
        }

        val right = Point(500f, 400f)
        val left = Point(140f, 400f)
        drag(right, left)
        drag(left, right)

        assertEquals(1, nextCount)
        assertEquals(1, previousCount)

        scenario.onActivity { view.pageTurnSwipes = false }
        drag(right, left)

        assertEquals(1, nextCount)
    }

    @Test
    fun zoomedSwipePansFirstAndTurnsFromTheHorizontalBoundary() {
        var nextCount = 0
        scenario.onActivity {
            view.layout(0, 0, 640, 800)
            view.pageFit = PageFit.WIDTH
            view.pageTurnTaps = false
            view.onNextPage = { nextCount++ }
            view.showPage(source, 0, zoom = 2f)
        }

        val right = Point(520f, 400f)
        val left = Point(120f, 400f)
        drag(right, left)
        assertEquals(0, nextCount)
        assertTrue(viewport().panX < 0f)
        scenario.onActivity {
            assertEquals(0.75f, requireNotNull(view.visiblePageCenter()).x, 0.001f)
        }

        drag(right, left)
        assertEquals(1, nextCount)
        assertEquals(2f, viewport().zoom, 0.0001f)
    }

    @Test
    fun viewStylusPointerUpDoesNotTurnPageFromRemainingFinger() {
        var nextCount = 0
        scenario.onActivity {
            view.layout(0, 0, 300, 300)
            view.tool = ReaderTool.VIEW
            view.pageFit = PageFit.PAGE
            view.editorSettings = AnnotationEditorSettings.defaults().copy(palmRejection = true)
            view.onNextPage = { nextCount++ }
        }
        val stylus = Point(250f, 150f)
        val finger = Point(50f, 150f)
        val downTime = SystemClock.uptimeMillis()

        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(10, STYLUS, stylus)))
        send(
            event(
                downTime, downTime + 10,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, finger),
            ),
        )
        send(
            event(
                downTime, downTime + 20, MotionEvent.ACTION_POINTER_UP,
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, finger),
            ),
        )
        send(event(downTime, downTime + 30, MotionEvent.ACTION_UP, Pointer(11, FINGER, finger)))

        assertEquals("The remaining finger must not finish the stylus gesture", 0, nextCount)
        tap(stylus)
        assertEquals("A fresh finger gesture must still turn the page", 1, nextCount)
    }

    @Test
    fun enteringHalfPageModeRealignsUnchangedTopPart() {
        val tallSource = createPdf(ApplicationProvider.getApplicationContext(), pageHeight = 1_200)
        try {
            scenario.onActivity {
                view.layout(0, 0, 300, 300)
                view.pageFit = PageFit.WIDTH
                view.showPage(tallSource, 0)
            }
            awaitRenderedPage()
            drag(Point(150f, 150f), Point(150f, 50f))
            val panned = viewport()
            scenario.onActivity { view.setHalfPagePart(0, halfPageMode = true) }

            assertTrue(viewport().panY > panned.panY)
            assertEquals(1f, viewport().zoom)
        } finally {
            tallSource.delete()
        }
    }

    @Test
    fun halfPageResizeKeepsSelectedHalfAnchoredAndReusesBitmap() {
        val tallSource = createPdf(ApplicationProvider.getApplicationContext(), pageHeight = 1_200)
        try {
            scenario.onActivity {
                view.layout(0, 0, 300, 600)
                view.pageFit = PageFit.WIDTH
                view.showPage(tallSource, 0)
            }
            awaitIdle()
            val bitmap = renderedBitmap()
            for (part in 0..1) {
                scenario.onActivity {
                    view.layout(0, 0, 300, 600)
                    view.setHalfPagePart(part, halfPageMode = true)
                }
                awaitIdle()
                assertEquals(if (part == 0) 300f else -300f, viewport().panY, 0.001f)

                scenario.onActivity { view.layout(0, 0, 300, 300) }
                awaitIdle()

                val resized = viewport()
                assertEquals(
                    "The selected half must stay anchored after height shrinks",
                    if (part == 0) 450f else -450f,
                    resized.panY,
                    0.001f,
                )
                assertEquals(1f, resized.zoom, 0.0001f)
                assertSame("Half-page resizing must reuse the rendered bitmap", bitmap, renderedBitmap())
            }
        } finally {
            tallSource.delete()
        }
    }

    @Test
    fun croppedHalfPageRefreshesDetailAsTheReaderMovesDown() {
        scenario.onActivity {
            view.layout(0, 0, 300, 450)
            view.pageFit = PageFit.WIDTH
            view.setHalfPagePart(0, halfPageMode = true)
            view.showPage(source, 0, crop = NormalizedRect(.3f, 0f, .6f, 1f))
        }
        awaitIdle()
        lateinit var first: Bitmap
        scenario.onActivity {
            first = requireNotNull(view.detailBitmap)
            view.setHalfPagePart(1, halfPageMode = true)
        }
        awaitIdle()
        scenario.onActivity {
            assertTrue(first !== requireNotNull(view.detailBitmap))
        }
    }

    @Test
    fun rasterFitsTheViewAndGrowsWithoutResettingViewport() {
        scenario.onActivity {
            view.layout(0, 0, 300, 300)
            view.showPage(source, 1)
        }
        awaitIdle()
        assertEquals(600, renderedBitmap().width)
        assertEquals(600, renderedBitmap().height)
        val before = viewport()

        scenario.onActivity { view.layout(0, 0, 500, 500) }
        awaitIdle()

        assertEquals(1000, renderedBitmap().width)
        assertEquals(1000, renderedBitmap().height)
        assertEquals(before, viewport())
        assertEquals(PDF_COLOR.argb, pageCenterColor())
    }

    @Test
    fun renderFailureReportsErrorAndClearsPreviousPage() {
        val failed = java.util.concurrent.CountDownLatch(1)
        scenario.onActivity {
            view.onRenderError = { failed.countDown() }
            view.showPage(File(source.parentFile, "missing-${UUID.randomUUID()}.pdf"), 0)
        }

        assertTrue(failed.await(5, TimeUnit.SECONDS))
        assertEquals(Color.rgb(18, 18, 18), pageCenterColor())
        scenario.onActivity { view.showPage(source, 0) }
        awaitRenderedPage()
    }

    @Test
    fun pageRenderingCompletesBeforeViewIsAttached() {
        scenario.onActivity { activity ->
            view = PdfPageView(activity)
            view.layout(0, 0, 300, 300)
            view.showPage(source, 0)
            assertFalse(view.isAttachedToWindow)
        }
        try {
            awaitRenderedPage()
        } finally {
            scenario.onActivity { activity -> activity.setContentView(view) }
        }
    }

    @Test
    fun repeatedResizePreservesZoomAndRenderedBitmap() {
        awaitIdle()
        val downTime = SystemClock.uptimeMillis()
        var eventTime = downTime
        var first = pagePoint(0.45f, 0.5f)
        var second = pagePoint(0.55f, 0.5f)
        send(event(downTime, eventTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, first)))
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(0, FINGER, first), Pointer(1, FINGER, second),
            ),
        )
        for (radius in listOf(0.075f, 0.125f, 0.2f, 0.3f, 0.4f)) {
            first = pagePoint(0.5f - radius, 0.5f)
            second = pagePoint(0.5f + radius, 0.5f)
            eventTime += 20
            send(
                event(
                    downTime, eventTime, MotionEvent.ACTION_MOVE,
                    Pointer(0, FINGER, first), Pointer(1, FINGER, second),
                ),
            )
        }
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(0, FINGER, first), Pointer(1, FINGER, second),
            ),
        )
        send(event(downTime, ++eventTime, MotionEvent.ACTION_UP, Pointer(0, FINGER, first)))
        val before = viewport()
        val bitmap = renderedBitmap()
        assertTrue("The page must be zoomed before resizing", before.zoom > 1f)

        repeat(3) {
            scenario.onActivity { view.layout(0, 0, view.width - 10, view.height - 10) }
            awaitIdle()
            val after = viewport()
            val resizedBitmap = renderedBitmap()
            assertEquals(
                "Resize must preserve zoom; bitmap reused=${bitmap === resizedBitmap}",
                before.zoom,
                after.zoom,
                0.0001f,
            )
            assertSame("Resize must reuse the rendered bitmap", bitmap, resizedBitmap)
            assertFalse("The displayed bitmap must remain usable", bitmap.isRecycled)
        }
    }

    @Test
    fun detachedAndReattachedViewRendersCurrentAndNextPage() {
        val replacement = createPdf(ApplicationProvider.getApplicationContext(), secondPageColor = Color.RED)
        try {
            scenario.onActivity { view.showPage(replacement, 0) }
            awaitRenderedPage()
            awaitIdle()
            scenario.onActivity {
                assertTrue(view.isAttachedToWindow)
                val parent = view.parent as ViewGroup
                val index = parent.indexOfChild(view)
                val layoutParams = view.layoutParams
                parent.removeView(view)
                assertFalse(view.isAttachedToWindow)
                parent.addView(view, index, layoutParams)
                assertTrue(view.isAttachedToWindow)
            }
            awaitRenderedPage()
            scenario.onActivity { view.showPage(replacement, 1) }
            awaitRenderedPage(Color.RED)
        } finally {
            replacement.delete()
        }
    }

    @Test
    fun twoFingerGesturePansAndZoomsWithoutCommittingPenStroke() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val before = viewport()
        val first = pagePoint(0.45f, 0.5f)
        val second = pagePoint(0.55f, 0.5f)
        val expandedFirst = pagePoint(0.425f, 0.5f)
        val expandedSecond = pagePoint(0.575f, 0.5f)
        val widerFirst = pagePoint(0.375f, 0.5f)
        val widerSecond = pagePoint(0.625f, 0.5f)
        val wideFirst = pagePoint(0.3f, 0.5f)
        val wideSecond = pagePoint(0.7f, 0.5f)
        val widestFirst = pagePoint(0.2f, 0.5f)
        val widestSecond = pagePoint(0.8f, 0.5f)
        val zoomedFirst = pagePoint(0.1f, 0.5f)
        val zoomedSecond = pagePoint(0.9f, 0.5f)
        val movedFirst = pagePoint(0.15f, 0.5f)
        val movedSecond = pagePoint(0.95f, 0.5f)
        val downTime = SystemClock.uptimeMillis()

        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, first)))
        send(
            event(
                downTime,
                downTime + 10,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(0, FINGER, first),
                Pointer(1, FINGER, second),
            ),
        )
        send(
            event(
                downTime,
                downTime + 20,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, expandedFirst),
                Pointer(1, FINGER, expandedSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 30,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, widerFirst),
                Pointer(1, FINGER, widerSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 50,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, wideFirst),
                Pointer(1, FINGER, wideSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 70,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, widestFirst),
                Pointer(1, FINGER, widestSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 90,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, zoomedFirst),
                Pointer(1, FINGER, zoomedSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 110,
                MotionEvent.ACTION_MOVE,
                Pointer(0, FINGER, movedFirst),
                Pointer(1, FINGER, movedSecond),
            ),
        )
        send(
            event(
                downTime,
                downTime + 130,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(0, FINGER, movedFirst),
                Pointer(1, FINGER, movedSecond),
            ),
        )
        send(event(downTime, downTime + 150, MotionEvent.ACTION_UP, Pointer(0, FINGER, movedFirst)))

        val after = viewport()
        assertTrue("before=$before after=$after", after.zoom > before.zoom)
        assertTrue("before=$before after=$after", after.panX > before.panX)
        assertTrue(added.isEmpty())

        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.pageFit = PageFit.PAGE
            view.setHalfPagePart(0)
        }
        assertEquals(after, viewport())
    }

    @Test
    fun twoFingerZoomIgnoresStylusMotionAndEndsWhenFingersLift() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.editorSettings = AnnotationEditorSettings.defaults().copy(palmRejection = true)
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val downTime = SystemClock.uptimeMillis()
        var eventTime = downTime
        var stylus = pagePoint(0.2f, 0.2f)
        var first = pagePoint(0.45f, 0.5f)
        var second = pagePoint(0.55f, 0.5f)
        fun move() {
            eventTime += 20
            send(
                event(
                    downTime, eventTime, MotionEvent.ACTION_MOVE,
                    Pointer(10, STYLUS, stylus), Pointer(11, FINGER, first), Pointer(12, FINGER, second),
                ),
            )
        }
        send(event(downTime, eventTime, MotionEvent.ACTION_DOWN, Pointer(10, STYLUS, stylus)))
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, first),
            ),
        )
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, first), Pointer(12, FINGER, second),
            ),
        )
        for (radius in listOf(0.075f, 0.125f, 0.2f, 0.3f, 0.4f)) {
            first = pagePoint(0.5f - radius, 0.5f)
            second = pagePoint(0.5f + radius, 0.5f)
            move()
        }
        val beforeStylusMove = viewport()
        assertTrue("Two fingers must still zoom with a stylus down", beforeStylusMove.zoom > 1f)
        assertTrue(added.isEmpty())

        stylus = pagePoint(0.8f, 0.8f)
        move()

        val afterStylusMove = viewport()
        assertEquals("Stylus movement must not zoom", beforeStylusMove.zoom, afterStylusMove.zoom, 0.0001f)
        assertEquals("Stylus movement must not pan X", beforeStylusMove.panX, afterStylusMove.panX, 0.001f)
        assertEquals("Stylus movement must not pan Y", beforeStylusMove.panY, afterStylusMove.panY, 0.001f)
        first = pagePoint(0.15f, 0.5f)
        second = pagePoint(0.95f, 0.5f)
        move()
        assertTrue("Moving both fingers must still pan", viewport().panX > afterStylusMove.panX)
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, first), Pointer(12, FINGER, second),
            ),
        )
        send(
            event(
                downTime, ++eventTime,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylus), Pointer(11, FINGER, first),
            ),
        )
        send(event(downTime, ++eventTime, MotionEvent.ACTION_UP, Pointer(10, STYLUS, stylus)))
        assertTrue(added.isEmpty())

        drag(pagePoint(0.4f, 0.4f), pagePoint(0.6f, 0.6f))
        assertEquals("A fresh stroke must work after the mixed gesture", 1, added.size)
    }

    @Test
    fun palmRejectionKeepsStylusStrokeThroughMixedPointerStream() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.editorSettings = AnnotationEditorSettings.defaults().copy(palmRejection = true)
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val stylusStart = pagePoint(0.25f, 0.25f)
        val stylusMiddle = pagePoint(0.4f, 0.4f)
        val stylusEnd = pagePoint(0.75f, 0.75f)
        val fingerStart = pagePoint(0.8f, 0.2f)
        val fingerEnd = pagePoint(0.7f, 0.3f)
        val downTime = SystemClock.uptimeMillis()

        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(10, STYLUS, stylusStart)))
        send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(10, STYLUS, stylusMiddle)))
        send(
            event(
                downTime,
                downTime + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylusMiddle),
                Pointer(11, FINGER, fingerStart),
            ),
        )
        send(
            event(
                downTime,
                downTime + 30,
                MotionEvent.ACTION_MOVE,
                Pointer(11, FINGER, fingerEnd),
                Pointer(10, STYLUS, stylusEnd),
            ),
        )
        send(
            event(
                downTime,
                downTime + 40,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylusEnd),
                Pointer(11, FINGER, fingerEnd),
            ),
        )
        send(event(downTime, downTime + 50, MotionEvent.ACTION_UP, Pointer(10, STYLUS, stylusEnd)))

        val stroke = added.single() as InkAnnotation
        assertEquals(0.25f, stroke.points.first().x, 0.000001f)
        assertEquals(0.25f, stroke.points.first().y, 0.000001f)
        assertEquals(0.75f, stroke.points.last().x, 0.000001f)
        assertEquals(0.75f, stroke.points.last().y, 0.000001f)
    }

    @Test
    fun palmRejectionTransfersFingerGestureToStylus() {
        val added = mutableListOf<PageAnnotation>()
        scenario.onActivity {
            view.editorSettings = AnnotationEditorSettings.defaults().copy(palmRejection = true)
            view.tool = ReaderTool.PEN
            view.onAddAnnotation = added::add
        }
        val fingerStart = pagePoint(0.1f, 0.8f)
        val fingerMove = pagePoint(0.2f, 0.7f)
        val stylusStart = pagePoint(0.3f, 0.3f)
        val stylusMove = pagePoint(0.5f, 0.5f)
        val stylusEnd = pagePoint(0.8f, 0.8f)
        val downTime = SystemClock.uptimeMillis()

        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(11, FINGER, fingerStart)))
        send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(11, FINGER, fingerMove)))
        send(
            event(
                downTime,
                downTime + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(11, FINGER, fingerMove),
                Pointer(10, STYLUS, stylusStart),
            ),
        )
        send(
            event(
                downTime,
                downTime + 30,
                MotionEvent.ACTION_MOVE,
                Pointer(10, STYLUS, stylusMove),
                Pointer(11, FINGER, fingerMove),
            ),
        )
        send(
            event(
                downTime,
                downTime + 40,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(10, STYLUS, stylusMove),
                Pointer(11, FINGER, fingerMove),
            ),
        )
        send(event(downTime, downTime + 50, MotionEvent.ACTION_MOVE, Pointer(10, STYLUS, stylusEnd)))
        send(event(downTime, downTime + 60, MotionEvent.ACTION_UP, Pointer(10, STYLUS, stylusEnd)))

        val stroke = added.single() as InkAnnotation
        assertEquals(0.3f, stroke.points.first().x, 0.000001f)
        assertEquals(0.3f, stroke.points.first().y, 0.000001f)
        assertEquals(0.8f, stroke.points.last().x, 0.000001f)
        assertEquals(0.8f, stroke.points.last().y, 0.000001f)
        assertFalse(stroke.points.any { abs(it.x - 0.1f) <= 0.000001f && abs(it.y - 0.8f) <= 0.000001f })
        assertFalse(stroke.points.any { abs(it.x - 0.2f) <= 0.000001f && abs(it.y - 0.7f) <= 0.000001f })
    }

    @Test
    fun eyedropperSamplesPdfBitmapAndReturnsToPreviousTool() {
        val sampled = mutableListOf<AnnotationColor>()
        scenario.onActivity {
            view.tool = ReaderTool.PEN
            view.onSampleColor = sampled::add
            view.startEyedropper()
        }

        tap(pagePoint(0.5f, 0.5f))

        assertEquals(listOf(PDF_COLOR), sampled)
        scenario.onActivity {
            assertEquals(ReaderTool.PEN, view.tool)
            assertFalse(view.eyedropperActive)
        }
    }

    @Test
    fun lassoReturnsIntersectingAnnotationIds() {
        val selections = mutableListOf<Set<String>>()
        scenario.onActivity {
            view.annotations = listOf(
                rectangle("inside", 0.1f, 0.1f, 0.2f, 0.2f),
                rectangle("outside", 0.7f, 0.7f, 0.8f, 0.8f),
            )
            view.tool = ReaderTool.LASSO
            view.onSelectionChange = selections::add
        }

        drag(pagePoint(0.05f, 0.05f), pagePoint(0.3f, 0.3f))

        assertEquals(setOf("inside"), selections.single())
    }

    @Test
    fun selectedBatchMoveEmitsOneFullPageUpdate() {
        val updates = mutableListOf<List<PageAnnotation>>()
        val first = rectangle("first", 0.1f, 0.1f, 0.2f, 0.2f)
        val second = rectangle("second", 0.4f, 0.4f, 0.5f, 0.5f)
        scenario.onActivity {
            view.annotations = listOf(first, second)
            view.selectedAnnotationIds = setOf(first.id, second.id)
            view.tool = ReaderTool.SELECT
            view.onUpdateAnnotations = updates::add
        }

        drag(pagePoint(0.15f, 0.15f), pagePoint(0.25f, 0.25f))

        assertEquals(1, updates.size)
        assertEquals(0.2f, updates.single()[0].normalizedBounds().left, 0.001f)
        assertEquals(0.5f, updates.single()[1].normalizedBounds().left, 0.001f)
    }

    @Test
    fun eraserGestureEmitsOneBatchDelete() {
        val deletes = mutableListOf<Set<String>>()
        scenario.onActivity {
            view.annotations = listOf(
                rectangle("first", 0.15f, 0.45f, 0.25f, 0.55f),
                rectangle("second", 0.65f, 0.45f, 0.75f, 0.55f),
            )
            view.tool = ReaderTool.ERASER
            view.onDeleteAnnotations = deletes::add
        }

        drag(pagePoint(0.2f, 0.5f), pagePoint(0.7f, 0.5f))

        assertEquals(listOf(setOf("first", "second")), deletes)
    }

    @Test
    fun symbolRotationEmitsOneFullPageUpdate() {
        val updates = mutableListOf<List<PageAnnotation>>()
        val symbol = SymbolAnnotation(
            id = "symbol",
            symbolId = "sharp",
            center = NormalizedPoint(0.5f, 0.5f),
            size = 0.2f,
            rotationDegrees = 0f,
            color = AnnotationColor.BLACK,
            opacity = 255,
        )
        scenario.onActivity {
            view.annotations = listOf(symbol)
            view.selectedAnnotationIds = setOf(symbol.id)
            view.tool = ReaderTool.SELECT
            view.onUpdateAnnotations = updates::add
        }

        drag(pagePoint(0.5f, 0.4f), pagePoint(0.7f, 0.5f))

        assertEquals(1, updates.size)
        assertEquals(90f, (updates.single().single() as SymbolAnnotation).rotationDegrees, 0.001f)
    }

    @Test
    fun symbolTapRequestsNormalizedPlacementPoint() {
        val points = mutableListOf<NormalizedPoint>()
        scenario.onActivity {
            view.tool = ReaderTool.SYMBOL
            view.onRequestSymbol = points::add
        }

        tap(pagePoint(0.5f, 0.5f))

        assertEquals(0.5f, points.single().x, 0.001f)
        assertEquals(0.5f, points.single().y, 0.001f)
    }

    @Test
    fun plainTextTapRequestsOneNormalizedPlacementPoint() {
        val requests = mutableListOf<NormalizedPoint>()
        scenario.onActivity {
            view.tool = ReaderTool.TEXT_BOX
            view.onRequestPlainText = requests::add
        }

        tap(pagePoint(0.98f, 0.98f))
        val tapped = requests.single()
        assertEquals(0.98f, tapped.x, 0.001f)
        assertEquals(0.98f, tapped.y, 0.001f)
    }

    @Test
    fun selectedPlainTextCanMoveScaleAndRotateByTouch() {
        val updates = mutableListOf<PlainTextAnnotation>()
        val text = PlainTextAnnotation(
            id = "text",
            bounds = NormalizedRect(0.35f, 0.43f, 0.65f, 0.57f),
            text = "Repeat twice",
            fontSize = 0.036f,
        )
        scenario.onActivity {
            view.annotations = listOf(text)
            view.selectedAnnotationIds = setOf(text.id)
            view.tool = ReaderTool.SELECT
            view.onUpdateAnnotations = { annotations ->
                updates += annotations.single() as PlainTextAnnotation
                view.annotations = annotations
            }
        }

        val center = NormalizedPoint(0.58f, 0.55f)
        drag(pagePoint(0.5f, 0.5f), pagePoint(center.x, center.y))
        val moved = updates.single()
        assertEquals(text.bounds.left + 0.08f, moved.bounds.left, 0.001f)
        assertEquals(text.bounds.top + 0.05f, moved.bounds.top, 0.001f)

        val before = viewport()
        val downTime = SystemClock.uptimeMillis()
        val first = pagePoint(0.53f, 0.55f)
        val second = pagePoint(0.63f, 0.55f)
        val firstEnd = pagePoint(0.6f, 0.475f)
        val secondEnd = pagePoint(0.6f, 0.625f)
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(3, FINGER, first)))
        send(event(
            downTime, downTime + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            Pointer(3, FINGER, first), Pointer(11, FINGER, second),
        ))
        send(event(
            downTime, downTime + 20, MotionEvent.ACTION_MOVE,
            Pointer(3, FINGER, pagePoint(0.59f, 0.49f)),
            Pointer(11, FINGER, pagePoint(0.59f, 0.61f)),
        ))
        assertEquals("Transform previews must not persist intermediate moves", 1, updates.size)
        assertEquals(before, viewport())

        send(event(
            downTime, downTime + 30, MotionEvent.ACTION_POINTER_UP,
            Pointer(11, FINGER, secondEnd), Pointer(3, FINGER, firstEnd),
        ))
        assertEquals("Lifting one finger must not persist twice", 1, updates.size)
        val tail = pagePoint(0.1f, 0.1f)
        send(event(downTime, downTime + 40, MotionEvent.ACTION_MOVE, Pointer(3, FINGER, tail)))
        send(event(downTime, downTime + 50, MotionEvent.ACTION_UP, Pointer(3, FINGER, tail)))

        assertEquals(2, updates.size)
        val transformed = updates.last()
        assertEquals(moved.fontSize * 1.5f, transformed.fontSize, 0.0001f)
        assertEquals(90f, transformed.rotationDegrees, 0.1f)
        assertEquals(0.6f, (transformed.bounds.left + transformed.bounds.right) / 2f, 0.001f)
        assertEquals(0.55f, (transformed.bounds.top + transformed.bounds.bottom) / 2f, 0.001f)
        assertEquals(text.text, transformed.text)
        assertEquals(before, viewport())

        pinch(
            pagePoint(0.6f, 0.52f), pagePoint(0.6f, 0.58f),
            pagePoint(0.6f, 0.535f), pagePoint(0.6f, 0.565f),
        )
        assertEquals(3, updates.size)
        assertEquals(transformed.fontSize / 2f, updates.last().fontSize, 0.0001f)
        assertEquals(90f, updates.last().rotationDegrees, 0.1f)
        assertEquals(before, viewport())
    }

    @Test
    fun cancellingPlainTextPinchKeepsStoredTextAndAllowsAFreshDrag() {
        val text = PlainTextAnnotation(
            id = "text", bounds = NormalizedRect(0.35f, 0.43f, 0.65f, 0.57f),
            text = "Repeat twice", fontSize = 0.036f,
        )
        val updates = mutableListOf<PlainTextAnnotation>()
        scenario.onActivity {
            view.tool = ReaderTool.SELECT
            view.annotations = listOf(text)
            view.selectedAnnotationIds = setOf(text.id)
            view.onUpdateAnnotations = { annotations ->
                updates += annotations.single() as PlainTextAnnotation
                view.annotations = annotations
            }
        }
        val before = viewport()

        pinch(
            pagePoint(0.45f, 0.5f), pagePoint(0.55f, 0.5f),
            pagePoint(0.4f, 0.5f), pagePoint(0.6f, 0.5f),
            cancel = true,
        )

        assertTrue(updates.isEmpty())
        assertEquals(before, viewport())
        scenario.onActivity { assertEquals(listOf(text), view.annotations) }

        drag(pagePoint(0.5f, 0.5f), pagePoint(0.6f, 0.5f))
        val moved = updates.single()
        assertEquals(text.bounds.left + 0.1f, moved.bounds.left, 0.001f)
        assertEquals(text.fontSize, moved.fontSize)
        assertEquals(text.rotationDegrees, moved.rotationDegrees)
    }

    @Test
    fun pinchStartingOutsideSelectedTextStillZoomsThePage() {
        val text = PlainTextAnnotation(
            id = "text", bounds = NormalizedRect(0.35f, 0.43f, 0.65f, 0.57f),
            text = "Repeat twice", fontSize = 0.036f,
        )
        var updates = 0
        scenario.onActivity {
            view.tool = ReaderTool.SELECT
            view.annotations = listOf(text)
            view.selectedAnnotationIds = setOf(text.id)
            view.onUpdateAnnotations = { updates++ }
        }
        val before = viewport()

        pinch(
            pagePoint(0.15f, 0.2f), pagePoint(0.25f, 0.2f),
            pagePoint(0.05f, 0.2f), pagePoint(0.65f, 0.2f),
        )

        assertTrue("A pinch outside text must still zoom the page", viewport().zoom > before.zoom)
        assertEquals(0, updates)
        scenario.onActivity { assertEquals(listOf(text), view.annotations) }
    }

    private fun awaitIdle(loader: PdfPageLoader = view.loader) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var idle = false
        while (!idle) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { idle = loader.isIdle }
            if (!idle) {
                check(SystemClock.uptimeMillis() < deadline) { "Page loader stayed busy" }
                SystemClock.sleep(10)
            }
        }
    }

    private fun renderedBitmap(): Bitmap {
        var bitmap: Bitmap? = null
        scenario.onActivity { bitmap = view.shownPage?.bitmap }
        return requireNotNull(bitmap)
    }

    private fun awaitRenderedPage(expectedColor: Int = PDF_COLOR.argb) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (pageCenterColor() != expectedColor && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(20)
        }
        assertEquals(expectedColor, pageCenterColor())
    }

    private fun pageCenterColor(): Int {
        var color = Color.TRANSPARENT
        scenario.onActivity { color = drawCenterPixel() }
        return color
    }

    private fun viewPoint(x: Float) = Point(view.width * x, view.height / 2f)

    private fun colorAt(x: Float): Int {
        var color = Color.TRANSPARENT
        scenario.onActivity { color = drawPixel((view.width * x).toInt(), view.height / 2) }
        return color
    }

    private fun awaitColorAt(x: Float, expected: Int) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (colorAt(x) != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20)
        assertEquals(expected, colorAt(x))
    }

    private fun drawCenterPixel(): Int = drawPixel(view.width / 2, view.height / 2)

    private fun drawPixel(x: Int, y: Int): Int {
        val output = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        return try {
            view.draw(Canvas(output))
            output.getPixel(x, y)
        } finally {
            output.recycle()
        }
    }

    private fun viewport(): PdfViewport {
        var result: PdfViewport? = null
        scenario.onActivity { result = view.currentViewport }
        return requireNotNull(result)
    }

    private fun pagePoint(x: Float, y: Float): Point {
        var result: Point? = null
        scenario.onActivity {
            val size = min(view.width, view.height).toFloat()
            result = Point(
                x = (view.width - size) / 2f + size * x,
                y = (view.height - size) / 2f + size * y,
            )
        }
        return requireNotNull(result)
    }

    private fun tap(point: Point) = drag(point, point)

    private fun pinch(first: Point, second: Point, firstEnd: Point, secondEnd: Point, cancel: Boolean = false) {
        val downTime = SystemClock.uptimeMillis()
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(3, FINGER, first)))
        send(event(
            downTime, downTime + 10,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            Pointer(3, FINGER, first), Pointer(11, FINGER, second),
        ))
        for (step in 1..4) {
            val fraction = step / 4f
            send(event(
                downTime, downTime + 10L + step * 20, MotionEvent.ACTION_MOVE,
                Pointer(3, FINGER, Point(
                    first.x + (firstEnd.x - first.x) * fraction,
                    first.y + (firstEnd.y - first.y) * fraction,
                )),
                Pointer(11, FINGER, Point(
                    second.x + (secondEnd.x - second.x) * fraction,
                    second.y + (secondEnd.y - second.y) * fraction,
                )),
            ))
        }
        if (cancel) {
            send(event(
                downTime, downTime + 100, MotionEvent.ACTION_CANCEL,
                Pointer(3, FINGER, firstEnd), Pointer(11, FINGER, secondEnd),
            ))
        } else {
            send(event(
                downTime, downTime + 100,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                Pointer(3, FINGER, firstEnd), Pointer(11, FINGER, secondEnd),
            ))
            send(event(downTime, downTime + 110, MotionEvent.ACTION_UP, Pointer(3, FINGER, firstEnd)))
        }
    }

    private fun drag(start: Point, end: Point, finishAction: Int = MotionEvent.ACTION_UP) {
        val downTime = SystemClock.uptimeMillis()
        send(event(downTime, downTime, MotionEvent.ACTION_DOWN, Pointer(0, FINGER, start)))
        send(event(downTime, downTime + 10, MotionEvent.ACTION_MOVE, Pointer(0, FINGER, end)))
        send(event(downTime, downTime + 20, finishAction, Pointer(0, FINGER, end)))
    }

    private fun send(event: MotionEvent) {
        scenario.onActivity {
            assertTrue(view.dispatchTouchEvent(event))
            event.recycle()
        }
    }

    private fun event(
        downTime: Long,
        eventTime: Long,
        action: Int,
        vararg pointers: Pointer,
    ): MotionEvent = MotionEvent.obtain(
        downTime,
        eventTime,
        action,
        pointers.size,
        pointers.map { pointer ->
            MotionEvent.PointerProperties().apply {
                id = pointer.id
                toolType = pointer.toolType
            }
        }.toTypedArray(),
        pointers.map { pointer ->
            MotionEvent.PointerCoords().apply {
                x = pointer.point.x
                y = pointer.point.y
                pressure = 1f
                size = 0.1f
            }
        }.toTypedArray(),
        0,
        0,
        1f,
        1f,
        0,
        0,
        if (pointers.any { it.toolType == STYLUS }) {
            InputDevice.SOURCE_STYLUS
        } else {
            InputDevice.SOURCE_TOUCHSCREEN
        },
        0,
    )

    private fun createPdf(
        context: Context,
        pageHeight: Int = 300,
        secondPageColor: Int = PDF_COLOR.argb,
        thirdPageColor: Int? = null,
    ): File {
        val file = File(context.cacheDir, "input-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            listOfNotNull(PDF_COLOR.argb, secondPageColor, thirdPageColor).forEachIndexed { index, color ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(300, pageHeight, index + 1).create())
                page.canvas.drawColor(color)
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }

    private fun rectangle(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): ShapeAnnotation = ShapeAnnotation(
        id = id,
        kind = ShapeKind.RECTANGLE,
        start = NormalizedPoint(left, top),
        end = NormalizedPoint(right, bottom),
        width = 0.004f,
    )

    private data class Point(val x: Float, val y: Float)

    private data class Pointer(val id: Int, val toolType: Int, val point: Point)

    private companion object {
        val PDF_COLOR = AnnotationColor(Color.rgb(20, 80, 160))
        const val FINGER = MotionEvent.TOOL_TYPE_FINGER
        const val STYLUS = MotionEvent.TOOL_TYPE_STYLUS
    }
}
