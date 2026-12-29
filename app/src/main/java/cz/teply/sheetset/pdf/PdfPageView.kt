package cz.teply.sheetset.pdf

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import cz.teply.sheetset.R
import cz.teply.sheetset.settings.AnnotationTextSize
import cz.teply.sheetset.settings.DEFAULT_PDF_ZOOM_PERCENT
import cz.teply.sheetset.settings.PageFit
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ReaderTool {
    VIEW,
    SELECT,
    LASSO,
    PEN,
    HIGHLIGHTER,
    UNDERLINE,
    STRIKE_THROUGH,
    TEXT_BOX,
    SYMBOL,
    LINE,
    ARROW,
    RECTANGLE,
    ELLIPSE,
    ERASER,
}

/** A page next to the shown one, with the annotations drawn on it. */
internal data class PdfPageTarget(
    val file: File,
    val pageIndex: Int,
    val annotations: List<PageAnnotation> = emptyList(),
    val crop: NormalizedRect = FULL_PAGE,
)

/** Without a [sharedLoader] the view prepares pages for itself and releases them when it is detached. */
internal class PdfPageView(
    context: Context,
    private val sharedLoader: PdfPageLoader? = null,
) : View(context), PdfPageLoader.Client {
    private class NearbyPage(val source: PdfSource, val target: PdfPageTarget) {
        fun isPage(file: File, index: Int) = source.file === file && target.pageIndex == index
    }

    private class PageDetail(val request: PdfDetailRequest, val bitmap: Bitmap)

    private data class TextGesture(
        val original: PlainTextAnnotation,
        val stored: PlainTextAnnotation,
        val firstId: Int,
        val secondId: Int,
        val focusX: Float,
        val focusY: Float,
        val span: Float,
        val angle: Float,
        val page: RectF,
        val fingersActive: Boolean = true,
    )

    val loader = sharedLoader ?: PdfPageLoader(context)
    private val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val placeholderPaint = Paint().apply { color = Color.WHITE }
    private val symbolTypeface = requireNotNull(
        ResourcesCompat.getFont(context, R.font.noto_music_regular),
    )
    private val annotationPictures = AnnotationPictures(symbolTypeface)
    private var requestedZoom = DEFAULT_PDF_ZOOM_PERCENT / 100f
    private var viewport = PdfViewport(zoom = requestedZoom, panX = 0f, panY = 0f)
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (textGesture != null) return false
                if (activeStylusPointerIds.isNotEmpty() && !multiTouchActive) return false
                viewport = viewport.scaledAndMoved(
                    factor = detector.scaleFactor,
                    previousFocusX = lastCentroidX,
                    previousFocusY = lastCentroidY,
                    focusX = detector.focusX - width / 2f,
                    focusY = detector.focusY - height / 2f,
                )
                scaleAppliedForEvent = true
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                if (textGesture != null) return
                publishZoom()
                refreshDetail()
            }
        },
    )

    private var source: PdfSource? = null
    private var pageIndex = -1
    private var crop = FULL_PAGE
    override var shownPage: RenderedPdfPage? = null
        private set
    override var wantedPage: PdfPageRequest? = null
        private set
    override var wantedDetail: PdfDetailRequest? = null
        private set
    override val nearbyPages: List<PdfPageRequest>
        get() = if (resizing) emptyList() else (listOfNotNull(next, previous) + besides).mapNotNull(::nearbyRequest)
    private val bitmap: Bitmap? get() = shownPage?.bitmap
    private var detail: PageDetail? = null
    val detailBitmap: Bitmap? get() = detail?.bitmap
    private var previous: NearbyPage? = null
    private var next: NearbyPage? = null
    // Pages for the other half of a spread that has no view yet.
    private var besides = emptyList<NearbyPage>()
    private var placeholder: PdfPageRasterSize? = null
    private var rasterZoom = 1f
    private var resizing = false
    private val finishResizing = Runnable {
        resizing = false
        loader.update()
    }
    private val pageGap = PAGE_GAP_DP * resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    // How far the shown page is dragged or still has to travel. The neighbor fills the other side.
    private var slide = 0f
    private var sliding = false
    // The page sliding out keeps the height it was scrolled to.
    private var outgoingScroll = 0f
    private var slideAnimator: ValueAnimator? = null
    private val settleSlide = Runnable(::animateSlideHome)
    private var halfPagePart = 0
    private var halfPageMode = false
    private var downX = 0f
    private var downY = 0f
    private var downPanX = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var activeViewPointerId: Int? = null
    private var lastTapAt = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private val previewPoints = mutableListOf<NormalizedPoint>()
    private var dragStart: NormalizedPoint? = null
    private var dragCurrent: NormalizedPoint? = null
    private var gestureOriginal: PageAnnotation? = null
    private var gesturePreview: Map<String, PageAnnotation> = emptyMap()
    private var resizeHandle: AnnotationHandle? = null
    private val erasedIds = mutableSetOf<String>()
    private val activeStylusPointerIds = mutableSetOf<Int>()
    private var activeEditorPointerId: Int? = null
    private var multiTouchActive = false
    private var scaleAppliedForEvent = false
    private var lastCentroidX = 0f
    private var lastCentroidY = 0f
    private var drawingOpacity = DEFAULT_ANNOTATION_OPACITY
    private var textGesture: TextGesture? = null

    init {
        isClickable = true
    }

    var tool = ReaderTool.VIEW
        set(value) {
            if (field == value) return
            field = value
            cancelPointerGesture()
            stopSlide()
        }
    var editorSettings = AnnotationEditorSettings.defaults()
    var activeDrawingPreset = editorSettings.presets.first()
        set(value) {
            field = value
            annotationColor = value.color
            drawingOpacity = value.opacity
            when (value.kind) {
                DrawingPresetKind.PEN, DrawingPresetKind.MARKER -> {
                    penWidth = value.normalizedWidth()
                }
                DrawingPresetKind.HIGHLIGHTER -> {
                    highlighterWidth = value.normalizedWidth()
                    highlighterOpacity = value.opacity
                }
            }
        }
    var annotationColor = AnnotationColor.BLACK
    var annotationOpacity = DEFAULT_ANNOTATION_OPACITY
        set(value) {
            require(value in 0..255) { "Invalid annotation opacity" }
            field = value
        }
    var penWidth = 0.004f
    var highlighterWidth = 0.016f
    var shapeWidth = 0.004f
    var straightLine = false
    var textSize = AnnotationTextSize.MEDIUM
    var highlighterOpacity = LEGACY_HIGHLIGHTER_OPACITY
        set(value) {
            require(value in 0..255) { "Invalid highlighter opacity" }
            field = value
        }
    var pageFit = PageFit.PAGE
        set(value) {
            if (field == value) return
            field = value
            if (value == PageFit.WIDTH) applyHalfPagePart() else clampPan()
            loadPage()
            refreshDetail()
            invalidate()
        }
    var pageTurnTaps = true
    var pageTurnSwipes = true

    /** Lets a swipe drag the page. Off when a turn does not replace this whole view. */
    var pageFollowsSwipe = true
    var annotations: List<PageAnnotation> = emptyList()
        set(value) {
            textGesture?.let { gesture ->
                if (value.firstOrNull { it.id == gesture.stored.id } != gesture.stored) cancelPointerGesture()
            }
            field = value
            invalidate()
        }
    var selectedAnnotationIds: Set<String> = emptySet()
        set(value) {
            require(value.size <= MAX_ANNOTATIONS_PER_PAGE) { "Too many selected annotations" }
            textGesture?.let { gesture ->
                if (value != setOf(gesture.stored.id)) cancelPointerGesture()
            }
            field = value.toSet()
            invalidate()
        }
    val currentViewport: PdfViewport get() = viewport
    var eyedropperActive = false
        private set
    var onPreviousPage: () -> Unit = {}
    var onNextPage: () -> Unit = {}
    var onPageClick: () -> Unit = {}
    var onZoomChanged: (Float) -> Unit = {}
    var onSelectionChange: (Set<String>) -> Unit = {}
    var onAddAnnotation: (PageAnnotation) -> Unit = {}
    var onUpdateAnnotations: (List<PageAnnotation>) -> Unit = {}
    var onDeleteAnnotations: (Set<String>) -> Unit = {}
    var onSampleColor: (AnnotationColor) -> Unit = {}
    var onRequestPlainText: (NormalizedPoint) -> Unit = {}
    internal var onPageBoundsChanged: (RectF?) -> Unit = {}
    var onRequestSymbol: (NormalizedPoint) -> Unit = {}
    var onRequestMarkup: (MarkupKind, NormalizedPoint, NormalizedPoint) -> Unit = { _, _, _ -> }
    var onRenderError: () -> Unit = {}

    internal fun displayedPageBounds(): RectF? = bitmap?.let(::pageBounds)

    internal fun visiblePageCenter(): NormalizedPoint? {
        val page = displayedPageBounds() ?: return null
        val visible = crop.areaOn(page)
        if (!visible.intersect(0f, 0f, width.toFloat(), height.toFloat())) return null
        return normalizePoint(visible.centerX(), visible.centerY(), PageBounds(page.left, page.top, page.width(), page.height()))
    }

    internal fun measurePlainText(text: String, anchor: NormalizedPoint, fontSize: Float): NormalizedRect? =
        shownPage?.let { page ->
            AnnotationRenderer.plainTextBounds(
                text, anchor, fontSize, page.pageWidth.toFloat(), page.pageHeight.toFloat(),
            )
        }

    fun showPage(
        file: File,
        index: Int,
        zoom: Float = requestedZoom,
        previous: PdfPageTarget? = null,
        next: PdfPageTarget? = null,
        besides: List<PdfPageTarget> = emptyList(),
        crop: NormalizedRect = FULL_PAGE,
    ) {
        loader.add(this)
        val turned = source?.file !== file || pageIndex != index
        val recropped = this.crop != crop
        if (turned) {
            cancelPointerGesture()
            continueSlideInto(file, index)
            source = sourceOf(file)
            pageIndex = index
            placeholder = loader.paperSize
            shownPage = null
            clearDetail()
        } else if (recropped) {
            cancelPointerGesture()
            stopSlide()
            clearDetail()
        }
        this.crop = crop
        this.previous = previous?.let { NearbyPage(sourceOf(it.file), it) }
        this.next = next?.let { NearbyPage(sourceOf(it.file), it) }
        this.besides = besides.map { NearbyPage(sourceOf(it.file), it) }
        if (turned || recropped || requestedZoom != zoom) {
            requestedZoom = zoom
            rasterZoom = pageRasterZoom(zoom)
            resetViewport(zoom)
            if (!turned && pageFit == PageFit.WIDTH) applyHalfPagePart()
            loadPage()
            onPageBoundsChanged(displayedPageBounds())
            refreshDetail()
            invalidate()
        } else {
            loader.update()
        }
    }

    // One reader session holds the same immutable file, so its size and date are read once.
    private fun sourceOf(file: File): PdfSource =
        (listOf(source, previous?.source, next?.source) + besides.map { it.source })
            .firstOrNull { it?.file === file } ?: PdfSource(file)

    private fun resetViewport(zoom: Float) {
        viewport = PdfViewport(zoom = zoom, panX = 0f, panY = 0f)
        lastTapAt = 0L
    }

    private fun publishZoom() {
        if (requestedZoom == viewport.zoom) return
        requestedZoom = viewport.zoom
        if (requestedZoom == 1f) {
            rasterZoom = 1f
            loadPage()
        }
        onZoomChanged(requestedZoom)
    }

    fun setHalfPagePart(part: Int, halfPageMode: Boolean = false) {
        require(part in 0..1) { "Invalid half-page part" }
        if (halfPagePart == part && this.halfPageMode == halfPageMode) return
        if (halfPageMode && !this.halfPageMode) {
            resetViewport(viewport.zoom)
        }
        lastTapAt = 0L
        this.halfPageMode = halfPageMode
        halfPagePart = part
        if (pageFit == PageFit.WIDTH) {
            applyHalfPagePart()
            refreshDetail()
            invalidate()
        }
    }

    fun startEyedropper() {
        activeEditorPointerId = null
        resetGesture()
        eyedropperActive = true
    }

    fun cancelEyedropper() {
        eyedropperActive = false
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width == oldWidth && height == oldHeight) return
        if (textGesture != null) cancelPointerGesture()
        stopSlide()
        clearDetail()
        if (oldWidth > 0 && oldHeight > 0) {
            // A keyboard or a rotation can pass through many sizes. Prepare neighbors for the last one.
            resizing = true
            removeCallbacks(finishResizing)
            postDelayed(finishResizing, RESIZE_SETTLE_MS)
        }
        if (halfPageMode && pageFit == PageFit.WIDTH) applyHalfPagePart() else clampPan()
        loadPage()
        refreshDetail()
        onPageBoundsChanged(displayedPageBounds())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(18, 18, 18))
        if (slide == 0f) {
            drawPage(canvas)
            return
        }
        val stride = width + pageGap
        canvas.withTranslation(x = slide) { drawPage(this) }
        val neighbor = slideTarget()
        if (neighbor != null) {
            canvas.withTranslation(x = if (slide < 0f) slide + stride else slide - stride) {
                drawNearbyPage(this, neighbor)
            }
        }
    }

    private fun drawPage(canvas: Canvas) {
        val page = bitmap
        if (page == null) {
            placeholder?.let { canvas.drawRect(crop.areaOn(restingBounds(it.width, it.height, crop)), placeholderPaint) }
            return
        }
        val bounds = pageBounds(page)
        if (crop == FULL_PAGE) drawPageContent(canvas, page, bounds)
        else canvas.withClip(crop.areaOn(bounds)) { drawPageContent(this, page, bounds) }
    }

    private fun drawPageContent(canvas: Canvas, page: Bitmap, bounds: RectF) {
        canvas.drawBitmap(page, null, bounds, pagePaint)
        detail?.let { canvas.drawBitmap(it.bitmap, null, it.request.boundsOn(bounds), pagePaint) }
        if (selectedAnnotationIds.isEmpty() && gesturePreview.isEmpty() && erasedIds.isEmpty()) {
            annotationPictures.draw(canvas, annotations, bounds)
        } else {
            drawEditedAnnotations(canvas, bounds)
        }
        previewAnnotation()?.let { preview ->
            AnnotationRenderer.draw(
                canvas = canvas,
                annotation = preview,
                page = bounds,
                symbolTypeface = symbolTypeface,
            )
        }
    }

    private fun drawEditedAnnotations(canvas: Canvas, bounds: RectF) {
        annotations.forEach { stored ->
            if (stored.id in erasedIds) return@forEach
            val annotation = gesturePreview[stored.id] ?: stored
            AnnotationRenderer.draw(
                canvas = canvas,
                annotation = annotation,
                page = bounds,
                symbolTypeface = symbolTypeface,
                selected = annotation.id in selectedAnnotationIds,
            )
            if (
                annotation is SymbolAnnotation &&
                selectedAnnotationIds.size == 1 &&
                annotation.id in selectedAnnotationIds
            ) {
                drawRotationHandle(canvas, annotation, bounds)
            }
        }
    }

    private fun drawNearbyPage(canvas: Canvas, nearby: NearbyPage) {
        val page = nearbyRequest(nearby)?.let(loader::cached)
            ?: loader.cachedAtAnySize(nearby.source, nearby.target.pageIndex)
        val size = page?.let { PdfPageRasterSize(it.bitmap.width, it.bitmap.height) }
            ?: bitmap?.let { PdfPageRasterSize(it.width, it.height) } ?: placeholder ?: return
        val area = nearby.target.crop
        val bounds = restingBounds(size.width, size.height, area).apply { offset(0f, outgoingScroll) }
        if (page == null) {
            canvas.drawRect(area.areaOn(bounds), placeholderPaint)
        } else {
            canvas.withClip(area.areaOn(bounds)) {
                drawBitmap(page.bitmap, null, bounds, pagePaint)
                annotationPictures.draw(this, nearby.target.annotations, bounds)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && textGesture != null) cancelPointerGesture()
        trackStylusDown(event)
        val fingerCount = event.fingerCount()
        if (textGesture == null && event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && fingerCount == 2) {
            beginTextGesture(event)
        }
        if (textGesture != null) {
            handleTextGesture(event)
            trackStylusUp(event)
            return true
        }
        scaleAppliedForEvent = false
        trackFingerScale(event, fingerCount)
        val ownerId = activeEditorPointerId
        val ownerIndex = ownerId?.let(event::findPointerIndex) ?: -1
        val ownerIsStylus = ownerId != null && ownerId in activeStylusPointerIds
        val handled = when {
            event.actionMasked == MotionEvent.ACTION_CANCEL -> {
                cancelPointerGesture()
                if (slide != 0f) animateSlideHome()
                refreshDetail()
                true
            }
            shouldStylusTakeOver(event, ownerId) -> {
                cancelEditorPointer()
                startEditorPointer(event, event.actionIndex)
                true
            }
            multiTouchActive || fingerCount >= 2 -> {
                handleMultiTouch(event)
                true
            }
            ownerIsStylus && ownerIndex >= 0 && fingerCount > 0 -> handleEditorTouch(event)
            editorSettings.palmRejection && ownerIsStylus && fingerCount > 0 -> true
            else -> {
                when {
                    eyedropperActive -> handleEyedropperTouch(event)
                    tool == ReaderTool.VIEW -> {
                        if (handleViewTouch(event)) performClick()
                        true
                    }
                    else -> handleEditorTouch(event)
                }
            }
        }
        trackStylusUp(event)
        return handled
    }

    override fun performClick(): Boolean {
        super.performClick()
        onPageClick()
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loader.add(this)
        loadPage()
        refreshDetail()
    }

    override fun onDetachedFromWindow() {
        cancelPointerGesture()
        stopSlide()
        removeCallbacks(finishResizing)
        resizing = false
        clearDetail()
        shownPage = null
        wantedPage = null
        loader.remove(this)
        if (sharedLoader == null) loader.close()
        super.onDetachedFromWindow()
    }

    private fun beginTextGesture(event: MotionEvent) {
        if (tool != ReaderTool.SELECT || activeStylusPointerIds.isNotEmpty() || eyedropperActive) return
        val original = gestureOriginal as? PlainTextAnnotation ?: return
        if (selectedAnnotationIds != setOf(original.id)) return
        val page = displayedPageBounds() ?: return
        val first = activeEditorPointerId?.let(event::findPointerIndex) ?: return
        val second = event.actionIndex
        if (first < 0 || first == second) return
        val dx = event.getX(second) - event.getX(first)
        val dy = event.getY(second) - event.getY(first)
        val span = hypot(dx, dy)
        if (span < 1f) return
        val preview = gesturePreview[original.id] as? PlainTextAnnotation ?: original
        resetGesture()
        activeEditorPointerId = null
        textGesture = TextGesture(
            original = preview,
            stored = original,
            firstId = event.getPointerId(first),
            secondId = event.getPointerId(second),
            focusX = (event.getX(first) + event.getX(second)) / 2f - page.left,
            focusY = (event.getY(first) + event.getY(second)) / 2f - page.top,
            span = span,
            angle = atan2(dy, dx),
            page = page,
        )
        gesturePreview = mapOf(preview.id to preview)
        val cancel = MotionEvent.obtain(event)
        try {
            cancel.action = MotionEvent.ACTION_CANCEL
            scaleDetector.onTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    private fun handleTextGesture(event: MotionEvent) {
        val gesture = textGesture ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> cancelPointerGesture()
            MotionEvent.ACTION_MOVE -> updateTextGesture(event, gesture)
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (liftedId == gesture.firstId || liftedId == gesture.secondId) {
                    updateTextGesture(event, gesture)
                    textGesture = gesture.copy(fingersActive = false)
                }
            }
            MotionEvent.ACTION_UP -> {
                textGesture = null
                finishSelectionGesture()
                resetGesture()
            }
        }
    }

    private fun updateTextGesture(event: MotionEvent, gesture: TextGesture) {
        if (!gesture.fingersActive) return
        val first = event.findPointerIndex(gesture.firstId)
        val second = event.findPointerIndex(gesture.secondId)
        if (first < 0 || second < 0) return
        val dx = event.getX(second) - event.getX(first)
        val dy = event.getY(second) - event.getY(first)
        val span = hypot(dx, dy)
        if (span < 1f) return
        val transformed = gesture.original.transformed(
            scale = span / gesture.span,
            rotationDelta = Math.toDegrees((atan2(dy, dx) - gesture.angle).toDouble()).toFloat(),
            focusX = gesture.focusX,
            focusY = gesture.focusY,
            targetFocusX = (event.getX(first) + event.getX(second)) / 2f - gesture.page.left,
            targetFocusY = (event.getY(first) + event.getY(second)) / 2f - gesture.page.top,
            pageWidth = gesture.page.width(),
            pageHeight = gesture.page.height(),
        )
        gesturePreview = mapOf(transformed.id to transformed)
        invalidate()
    }

    private fun handleMultiTouch(event: MotionEvent) {
        val focus = fingerFocus(event)
        if (focus == null) {
            multiTouchActive = false
            refreshDetail()
            return
        }
        val centroidX = focus.first
        val centroidY = focus.second
        if (!multiTouchActive || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            activeViewPointerId = null
            activeEditorPointerId = null
            resetGesture()
            stopSlide()
            eyedropperActive = false
            multiTouchActive = true
        } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (!scaleAppliedForEvent) {
                viewport = viewport.scaledAndMoved(
                    factor = 1f,
                    previousFocusX = lastCentroidX,
                    previousFocusY = lastCentroidY,
                    focusX = centroidX,
                    focusY = centroidY,
                )
            }
            clampPan()
            invalidate()
        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
            multiTouchActive = false
            refreshDetail()
        }
        lastCentroidX = centroidX
        lastCentroidY = centroidY
    }

    private fun trackFingerScale(event: MotionEvent, fingerCount: Int) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || fingerCount == event.pointerCount) {
            scaleDetector.onTouchEvent(event)
            return
        }
        if (fingerCount == 0) return
        val indices = (0 until event.pointerCount).filter { index ->
            event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER
        }
        val actionIndex = indices.indexOf(event.actionIndex)
        val pointerAction = event.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP
        val action = when {
            !pointerAction -> event.actionMasked
            actionIndex < 0 -> MotionEvent.ACTION_MOVE
            fingerCount == 1 -> if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                MotionEvent.ACTION_DOWN
            } else {
                MotionEvent.ACTION_UP
            }
            else -> event.actionMasked or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        }
        val fingers = MotionEvent.obtain(
            event.downTime,
            event.eventTime,
            action,
            fingerCount,
            Array(fingerCount) { index ->
                MotionEvent.PointerProperties().also { event.getPointerProperties(indices[index], it) }
            },
            Array(fingerCount) { index ->
                MotionEvent.PointerCoords().also { event.getPointerCoords(indices[index], it) }
            },
            event.metaState,
            0,
            event.xPrecision,
            event.yPrecision,
            event.deviceId,
            event.edgeFlags,
            event.source,
            event.flags,
        )
        try {
            scaleDetector.onTouchEvent(fingers)
        } finally {
            fingers.recycle()
        }
    }

    private fun fingerFocus(event: MotionEvent): Pair<Float, Float>? {
        var count = 0
        var x = 0f
        var y = 0f
        repeat(event.pointerCount) { index ->
            if (
                !(event.actionMasked == MotionEvent.ACTION_POINTER_UP && index == event.actionIndex) &&
                event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER
            ) {
                count++
                x += event.getX(index)
                y += event.getY(index)
            }
        }
        return if (count == 0) {
            null
        } else {
            x / count - width / 2f to y / count - height / 2f
        }
    }

    private fun MotionEvent.fingerCount(): Int = (0 until pointerCount).count { index ->
        getToolType(index) == MotionEvent.TOOL_TYPE_FINGER
    }

    private fun cancelPointerGesture() {
        activeViewPointerId = null
        activeEditorPointerId = null
        multiTouchActive = false
        textGesture = null
        eyedropperActive = false
        sliding = false
        resetGesture()
    }

    private fun drawRotationHandle(
        canvas: Canvas,
        annotation: SymbolAnnotation,
        page: RectF,
    ) {
        val handle = annotation.resizeHandles(page.width(), page.height()).getValue(AnnotationHandle.ROTATION)
        val x = page.left + handle.x * page.width()
        val y = page.top + handle.y * page.height()
        val radius = max(6f, min(page.width(), page.height()) * 0.007f)
        canvas.drawCircle(x, y, radius, handlePaint)
        canvas.drawCircle(x, y, radius, handleStroke)
    }

    private fun trackStylusDown(event: MotionEvent) {
        if (
            event.actionMasked != MotionEvent.ACTION_DOWN &&
            event.actionMasked != MotionEvent.ACTION_POINTER_DOWN
        ) {
            return
        }
        val index = event.actionIndex
        if (event.getToolType(index) in STYLUS_TOOL_TYPES) {
            activeStylusPointerIds += event.getPointerId(index)
        }
    }

    private fun trackStylusUp(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                activeStylusPointerIds -= event.getPointerId(event.actionIndex)
            }
            MotionEvent.ACTION_CANCEL -> activeStylusPointerIds.clear()
        }
    }

    private fun handleEyedropperTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> sampleColor(event.x, event.y)
            MotionEvent.ACTION_CANCEL -> cancelEyedropper()
        }
        return true
    }

    private fun sampleColor(x: Float, y: Float) {
        val page = bitmap ?: return
        val point = normalizedPoint(x, y) ?: return
        val pixel = page.getPixel(
            (point.x * (page.width - 1)).roundToInt(),
            (point.y * (page.height - 1)).roundToInt(),
        )
        eyedropperActive = false
        onSampleColor(
            AnnotationColor(Color.rgb(Color.red(pixel), Color.green(pixel), Color.blue(pixel))),
        )
    }

    private fun handleViewTouch(event: MotionEvent): Boolean {
        var clicked = false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val index = event.actionIndex
                activeViewPointerId = event.getPointerId(index)
                downX = event.getX(index)
                downY = event.getY(index)
                downPanX = viewport.panX
                lastX = downX
                lastY = downY
                stopSlide()
            }
            MotionEvent.ACTION_MOVE -> {
                val index = activeViewPointerId?.let(event::findPointerIndex) ?: -1
                if (index < 0) {
                    activeViewPointerId = null
                } else if (followSwipe(event.getX(index) - downX, event.getY(index) - downY)) {
                    invalidate()
                } else if (canPan()) {
                    val x = event.getX(index)
                    val y = event.getY(index)
                    viewport = viewport.copy(
                        panX = viewport.panX + x - lastX,
                        panY = viewport.panY + y - lastY,
                    )
                    lastX = x
                    lastY = y
                    clampPan()
                    refreshDetail()
                    invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activeViewPointerId) activeViewPointerId = null
            }
            MotionEvent.ACTION_UP -> {
                val ownerId = activeViewPointerId
                activeViewPointerId = null
                if (event.getPointerId(event.actionIndex) == ownerId) {
                    clicked = finishViewGesture(event.getX(event.actionIndex), event.getY(event.actionIndex))
                } else if (slide != 0f) {
                    animateSlideHome()
                }
            }
        }
        return clicked
    }

    private fun finishViewGesture(x: Float, y: Float): Boolean {
        val dx = x - downX
        val dy = y - downY
        if (
            pageTurnSwipes &&
            abs(dx) > 80f &&
            abs(dx) > abs(dy) &&
            (viewport.zoom == 1f || bitmap?.let { page ->
                val limit = maxPanX(page)
                if (dx < 0f) downPanX <= -limit + 1f else downPanX >= limit - 1f
            } == true)
        ) {
            when {
                slide == 0f -> Unit
                slideTarget() == null -> animateSlideHome()
                // The turned page arrives with the next composition. Hold the drag until it does.
                else -> postDelayed(settleSlide, TURN_WAIT_MS)
            }
            if (dx < 0f) onNextPage() else onPreviousPage()
            return false
        }
        if (slide != 0f) animateSlideHome()
        if (hypot(dx, dy) > 24f) return false
        if (pageTurnTaps && x < width / 3f) {
            onPreviousPage()
            return false
        }
        if (pageTurnTaps && x > width * 2f / 3f) {
            onNextPage()
            return false
        }
        val now = System.currentTimeMillis()
        if (
            viewport.zoom > 1f &&
            now - lastTapAt < 300 &&
            hypot(x - lastTapX, y - lastTapY) < 60f
        ) {
            resetViewport(DEFAULT_PDF_ZOOM_PERCENT / 100f)
            if (pageFit == PageFit.WIDTH) applyHalfPagePart()
            publishZoom()
            refreshDetail()
            invalidate()
            return false
        }
        lastTapAt = now
        lastTapX = x
        lastTapY = y
        return true
    }

    private fun handleEditorTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val index = event.actionIndex
                if (isRejectedPalmPointer(event, index)) return true
                startEditorPointer(event, index)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = editorPointerIndex(event) ?: return true
                if (dragStart != null) {
                    if (tool == ReaderTool.PEN || tool == ReaderTool.HIGHLIGHTER) {
                        // Fast strokes arrive in batches. Without them curves turn into polygons.
                        repeat(event.historySize) { sample ->
                            normalizedPoint(
                                event.getHistoricalX(index, sample),
                                event.getHistoricalY(index, sample),
                            )?.let(::updateGesture)
                        }
                    }
                    normalizedPoint(event, index)?.let(::updateGesture)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                if (event.getPointerId(event.actionIndex) == activeEditorPointerId) {
                    finishEditorPointer(event, event.actionIndex)
                }
            }
            MotionEvent.ACTION_CANCEL -> cancelEditorPointer()
        }
        return true
    }

    private fun shouldStylusTakeOver(event: MotionEvent, ownerId: Int?): Boolean =
        editorSettings.palmRejection &&
            ownerId != null &&
            ownerId !in activeStylusPointerIds &&
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
            event.getToolType(event.actionIndex) in STYLUS_TOOL_TYPES

    private fun startEditorPointer(event: MotionEvent, index: Int) {
        activeEditorPointerId = event.getPointerId(index)
        val point = normalizedPoint(event, index)
        if (point == null) {
            activeEditorPointerId = null
        } else {
            beginGesture(point)
        }
    }

    private fun editorPointerIndex(event: MotionEvent): Int? {
        val pointerId = activeEditorPointerId ?: return null
        val index = event.findPointerIndex(pointerId)
        if (index >= 0) return index
        cancelEditorPointer()
        return null
    }

    private fun finishEditorPointer(event: MotionEvent, index: Int) {
        val point = normalizedPoint(event, index) ?: dragCurrent
        if (dragStart == null || point == null) {
            resetGesture()
        } else {
            updateGesture(point)
            finishGesture()
        }
        activeEditorPointerId = null
    }

    private fun cancelEditorPointer() {
        activeEditorPointerId = null
        resetGesture()
    }

    private fun isRejectedPalmPointer(event: MotionEvent, index: Int): Boolean =
        editorSettings.palmRejection &&
            event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER &&
            activeStylusPointerIds.isNotEmpty()

    private fun normalizedPoint(event: MotionEvent, index: Int): NormalizedPoint? =
        normalizedPoint(event.getX(index), event.getY(index))

    private fun normalizedPoint(x: Float, y: Float): NormalizedPoint? {
        val page = bitmap ?: return null
        val bounds = pageBounds(page)
        return normalizePoint(
            x,
            y,
            PageBounds(bounds.left, bounds.top, bounds.width(), bounds.height()),
        )?.takeIf { it.x in crop.left..crop.right && it.y in crop.top..crop.bottom }
    }

    private fun beginGesture(point: NormalizedPoint) {
        resetGesture()
        dragStart = point
        dragCurrent = point
        when (tool) {
            ReaderTool.SELECT -> beginSelection(point)
            ReaderTool.PEN, ReaderTool.HIGHLIGHTER -> previewPoints.add(point)
            ReaderTool.ERASER -> eraseAt(point)
            else -> Unit
        }
        invalidate()
    }

    private fun updateGesture(point: NormalizedPoint) {
        dragCurrent = point
        when (tool) {
            ReaderTool.SELECT -> updateSelectionGesture(point)
            ReaderTool.PEN, ReaderTool.HIGHLIGHTER -> {
                val previous = previewPoints.lastOrNull()
                if (previous == null || distance(previous, point) > 0.001f) {
                    if (previewPoints.size < MAX_POINTS_PER_INK) previewPoints.add(point)
                }
            }
            ReaderTool.ERASER -> eraseAt(point)
            else -> Unit
        }
        invalidate()
    }

    private fun finishGesture() {
        val start = dragStart
        val end = dragCurrent
        when (tool) {
            ReaderTool.SELECT -> finishSelectionGesture()
            ReaderTool.LASSO -> if (start != null && end != null) {
                bitmap?.let { page ->
                    val bounds = manualMarkup(start, end).single()
                    if (bounds.left >= crop.right || bounds.right <= crop.left ||
                        bounds.top >= crop.bottom || bounds.bottom <= crop.top
                    ) return@let updateSelection(emptySet())
                    updateSelection(annotations.lassoSelection(
                        NormalizedRect(
                            maxOf(bounds.left, crop.left),
                            maxOf(bounds.top, crop.top),
                            minOf(bounds.right, crop.right),
                            minOf(bounds.bottom, crop.bottom),
                        ),
                        page.width.toFloat(),
                        page.height.toFloat(),
                        crop,
                    ))
                }
            }
            ReaderTool.PEN -> addInk(InkKind.PEN, penWidth)
            ReaderTool.HIGHLIGHTER -> addInk(InkKind.HIGHLIGHTER, highlighterWidth)
            ReaderTool.UNDERLINE -> requestMarkup(MarkupKind.UNDERLINE, start, end)
            ReaderTool.STRIKE_THROUGH -> requestMarkup(MarkupKind.STRIKE_THROUGH, start, end)
            ReaderTool.TEXT_BOX -> end?.let(onRequestPlainText)
            ReaderTool.SYMBOL -> end?.let(onRequestSymbol)
            ReaderTool.LINE -> addShape(ShapeKind.LINE, start, end)
            ReaderTool.ARROW -> addShape(ShapeKind.ARROW, start, end)
            ReaderTool.RECTANGLE -> addShape(ShapeKind.RECTANGLE, start, end)
            ReaderTool.ELLIPSE -> addShape(ShapeKind.ELLIPSE, start, end)
            ReaderTool.ERASER -> finishEraseGesture()
            ReaderTool.VIEW -> Unit
        }
        resetGesture()
    }

    private fun beginSelection(point: NormalizedPoint) {
        val page = bitmap ?: return
        val selected = selectedAnnotationIds.singleOrNull()?.let { id ->
            annotations.firstOrNull { it.id == id }
        }
        resizeHandle = selected?.handleAt(point, crop.hitRadius(point, 0.04f / viewport.zoom))
        val hit = if (resizeHandle != null) {
            selected
        } else {
            annotations.topmostHit(
                point,
                crop.hitRadius(point, 0.025f / viewport.zoom),
                page.width.toFloat(),
                page.height.toFloat(),
                crop,
            )
        }
        updateSelection(
            when {
                hit == null -> emptySet()
                hit.id in selectedAnnotationIds -> selectedAnnotationIds
                else -> setOf(hit.id)
            },
        )
        gestureOriginal = hit
    }

    private fun updateSelectionGesture(point: NormalizedPoint) {
        val original = gestureOriginal ?: return
        val start = dragStart ?: return
        val page = bitmap ?: return
        val handle = resizeHandle
        val pageWidth = page.width.toFloat()
        val pageHeight = page.height.toFloat()
        gesturePreview = if (handle == null) {
            annotations.translateSelection(
                selectedAnnotationIds,
                point.x - start.x,
                point.y - start.y,
                pageWidth,
                pageHeight,
                crop,
            ).filter { it.id in selectedAnnotationIds }.associateBy(PageAnnotation::id)
        } else {
            mapOf(original.id to original.resized(handle, point, pageWidth, pageHeight))
        }
    }

    private fun finishSelectionGesture() {
        if (gesturePreview.isEmpty()) return
        val updated = annotations.map { gesturePreview[it.id] ?: it }
        if (updated != annotations) onUpdateAnnotations(updated)
    }

    private fun updateSelection(ids: Set<String>) {
        if (ids == selectedAnnotationIds) return
        selectedAnnotationIds = ids
        onSelectionChange(selectedAnnotationIds)
    }

    private fun requestMarkup(
        kind: MarkupKind,
        start: NormalizedPoint?,
        end: NormalizedPoint?,
    ) {
        if (start != null && end != null) onRequestMarkup(kind, start, end)
    }

    private fun addInk(kind: InkKind, width: Float) {
        if (previewPoints.isEmpty()) return
        add(
            InkAnnotation(
                id = UUID.randomUUID().toString(),
                kind = kind,
                width = width,
                points = strokePoints(previewPoints.toList(), straightLine),
                color = annotationColor,
                opacity = if (kind == InkKind.HIGHLIGHTER) {
                    highlighterOpacity
                } else {
                    drawingOpacity
                },
            ),
        )
    }

    private fun addShape(
        kind: ShapeKind,
        start: NormalizedPoint?,
        end: NormalizedPoint?,
    ) {
        if (start == null || end == null) return
        val raw = ShapeAnnotation(
            id = UUID.randomUUID().toString(),
            kind = kind,
            start = start,
            end = end,
            width = shapeWidth,
            color = annotationColor,
            opacity = annotationOpacity,
        )
        add(raw.resized(start, end))
    }

    private fun add(annotation: PageAnnotation) {
        onAddAnnotation(annotation)
    }

    private fun eraseAt(point: NormalizedPoint) {
        val page = bitmap ?: return
        val hit = annotations.asReversed().firstOrNull {
            it.id !in erasedIds && it.hitTest(
                point,
                crop.hitRadius(point, 0.025f / viewport.zoom),
                page.width.toFloat(),
                page.height.toFloat(),
            ) && it.editableIn(crop)
        } ?: return
        erasedIds += hit.id
    }

    private fun finishEraseGesture() {
        if (erasedIds.isEmpty()) return
        updateSelection(selectedAnnotationIds - erasedIds)
        onDeleteAnnotations(erasedIds.toSet())
    }

    private fun previewAnnotation(): PageAnnotation? {
        val start = dragStart ?: return null
        val end = dragCurrent ?: return null
        return when (tool) {
            ReaderTool.PEN -> previewInk(InkKind.PEN, penWidth)
            ReaderTool.HIGHLIGHTER -> previewInk(InkKind.HIGHLIGHTER, highlighterWidth)
            ReaderTool.UNDERLINE -> MarkupAnnotation(
                id = "preview",
                kind = MarkupKind.UNDERLINE,
                bounds = manualMarkup(start, end),
                color = annotationColor,
                opacity = annotationOpacity,
            )
            ReaderTool.STRIKE_THROUGH -> MarkupAnnotation(
                id = "preview",
                kind = MarkupKind.STRIKE_THROUGH,
                bounds = manualMarkup(start, end),
                color = annotationColor,
                opacity = annotationOpacity,
            )
            ReaderTool.LASSO -> ShapeAnnotation(
                id = "preview",
                kind = ShapeKind.RECTANGLE,
                start = start,
                end = end,
                width = 0.003f,
                color = AnnotationColor.BLACK,
                opacity = DEFAULT_ANNOTATION_OPACITY,
            ).resized(start, end)
            ReaderTool.LINE, ReaderTool.ARROW, ReaderTool.RECTANGLE, ReaderTool.ELLIPSE -> {
                val kind = when (tool) {
                    ReaderTool.LINE -> ShapeKind.LINE
                    ReaderTool.ARROW -> ShapeKind.ARROW
                    ReaderTool.RECTANGLE -> ShapeKind.RECTANGLE
                    ReaderTool.ELLIPSE -> ShapeKind.ELLIPSE
                    else -> error("Unsupported shape preview")
                }
                ShapeAnnotation(
                    id = "preview",
                    kind = kind,
                    start = start,
                    end = end,
                    width = shapeWidth,
                    color = annotationColor,
                    opacity = annotationOpacity,
                ).resized(start, end)
            }
            else -> null
        }
    }

    private fun previewInk(kind: InkKind, width: Float): InkAnnotation? =
        if (previewPoints.isEmpty()) {
            null
        } else {
            InkAnnotation(
                id = "preview",
                kind = kind,
                width = width,
                points = strokePoints(previewPoints, straightLine),
                color = annotationColor,
                opacity = if (kind == InkKind.HIGHLIGHTER) {
                    highlighterOpacity
                } else {
                    drawingOpacity
                },
            )
        }

    private fun resetGesture() {
        previewPoints.clear()
        dragStart = null
        dragCurrent = null
        gestureOriginal = null
        gesturePreview = emptyMap()
        resizeHandle = null
        erasedIds.clear()
        invalidate()
    }

    private fun NormalizedRect.areaOn(page: RectF) = RectF(
        page.left + left * page.width(), page.top + top * page.height(),
        page.left + right * page.width(), page.top + bottom * page.height(),
    )

    // Fit and pan the crop, but draw and hit-test all marks in original page coordinates.
    private fun pageBounds(page: Bitmap): RectF =
        fullBounds(page.width, page.height, crop, viewport.zoom, viewport.panX, viewport.panY)

    // Where a page rests after a turn: unzoomed, and from the top when it is taller than the view.
    private fun restingBounds(pageWidth: Int, pageHeight: Int, area: NormalizedRect): RectF =
        fullBounds(pageWidth, pageHeight, area, 1f, 0f, 0f, rest = true)

    private fun fullBounds(
        pageWidth: Int, pageHeight: Int, area: NormalizedRect, zoom: Float,
        panX: Float, panY: Float, rest: Boolean = false,
    ): RectF {
        val fit = baseScale(pageWidth, pageHeight, area) * zoom
        val drawWidth = pageWidth * fit
        val drawHeight = pageHeight * fit
        val left = (width - drawWidth * (area.left + area.right)) / 2f + panX
        val centeredTop = (height - drawHeight * (area.bottom - area.top)) / 2f
        val top = (if (rest && pageFit == PageFit.WIDTH) max(0f, centeredTop) else centeredTop) -
            area.top * drawHeight + panY
        // Centering an odd-height score on an even screen otherwise blends every
        // horizontal stave with the next pixel row, even at native resolution.
        if (zoom == 1f && panX == 0f && panY == 0f) {
            val x = left.roundToInt().toFloat()
            val y = top.roundToInt().toFloat()
            return RectF(x, y, x + drawWidth.roundToInt().coerceAtLeast(1), y + drawHeight.roundToInt().coerceAtLeast(1))
        }
        return RectF(left, top, left + drawWidth, top + drawHeight)
    }

    private fun baseScale(pageWidth: Int, pageHeight: Int, area: NormalizedRect): Float {
        val fitWidth = width / (pageWidth * (area.right - area.left))
        return when (pageFit) {
            PageFit.PAGE -> min(fitWidth, height / (pageHeight * (area.bottom - area.top)))
            PageFit.WIDTH -> fitWidth
        }
    }

    private fun canPan(): Boolean {
        val page = bitmap ?: return false
        return maxPanX(page) > 0f || maxPanY(page) > 0f
    }

    private fun clampPan() {
        val page = bitmap ?: return
        viewport = viewport.copy(
            panX = viewport.panX.coerceIn(-maxPanX(page), maxPanX(page)),
            panY = viewport.panY.coerceIn(-maxPanY(page), maxPanY(page)),
        )
    }

    private fun applyHalfPagePart() {
        val page = bitmap ?: return
        viewport = viewport.copy(
            panX = 0f,
            panY = halfPagePan(maxPanY(page), halfPagePart),
        )
    }

    private fun maxPanX(page: Bitmap): Float =
        max(0f, (page.width * (crop.right - crop.left) * baseScale(page.width, page.height, crop) * viewport.zoom - width) / 2f)

    private fun maxPanY(page: Bitmap): Float =
        max(0f, (page.height * (crop.bottom - crop.top) * baseScale(page.width, page.height, crop) * viewport.zoom - height) / 2f)

    private fun pageRequest(source: PdfSource, index: Int, zoom: Float): PdfPageRequest? =
        if (width < 1 || height < 1) null else PdfPageRequest(source, index, width, height, pageFit, zoom)

    private fun nearbyRequest(nearby: NearbyPage): PdfPageRequest? =
        pageRequest(nearby.source, nearby.target.pageIndex, pageRasterZoom(requestedZoom))

    /** Shows the best prepared page and asks for another only when that one lacks pixels. */
    private fun loadPage() {
        val source = source ?: return
        val request = pageRequest(source, pageIndex, rasterZoom)
        wantedPage = null
        if (request != null && !shows(request)) {
            val ready = loader.cached(request)
                ?: if (shownPage == null) loader.cachedAtAnySize(source, pageIndex) else null
            if (ready != null) displayPage(ready)
            if (!shows(request)) wantedPage = request
        }
        loader.update()
    }

    // A pinch changes the viewport while the base raster stays at fit. Keep
    // that raster during zoomed resizes and refresh only the detail tile.
    private fun shows(request: PdfPageRequest): Boolean =
        shownPage?.covers(request, loader.maxPagePixels, atPageFit = viewport.zoom == 1f) == true

    private fun displayPage(page: RenderedPdfPage) {
        val firstRender = shownPage == null
        shownPage = page
        loader.paperSize = PdfPageRasterSize(page.pageWidth, page.pageHeight)
        if (firstRender && pageFit == PageFit.WIDTH) applyHalfPagePart() else clampPan()
        onPageBoundsChanged(displayedPageBounds())
        invalidate()
    }

    override fun onPageLoaded(page: RenderedPdfPage?) {
        wantedPage = null
        if (page != null) {
            displayPage(page)
            refreshDetail()
        } else {
            placeholder = null
            invalidate()
            onRenderError()
        }
    }

    /** Asks for the visible part of a zoomed page at screen resolution, once the fingers stop scaling. */
    private fun refreshDetail() {
        val source = source ?: return
        val page = bitmap ?: return
        if (multiTouchActive || width < 1 || height < 1) return
        val bounds = pageBounds(page)
        if (bounds.width() <= page.width * MAX_PAGE_UPSCALE) {
            clearDetail()
            return
        }
        val pageWidth = bounds.width().roundToInt()
        val pageHeight = bounds.height().roundToInt()
        val left = (-bounds.left).toInt().coerceIn(0, pageWidth - 1)
        val top = (-bounds.top).toInt().coerceIn(0, pageHeight - 1)
        val request = PdfDetailRequest(
            source, pageIndex, pageWidth, pageHeight, left, top,
            width = min(width, pageWidth - left),
            height = min(height, pageHeight - top),
        )
        if (request == wantedDetail) return
        if (request == detail?.request) {
            wantedDetail = null
            return
        }
        wantedDetail = request
        loader.update()
    }

    override fun onDetailLoaded(request: PdfDetailRequest, bitmap: Bitmap?) {
        val current = request.source == source && request.index == pageIndex && shownPage != null
        if (wantedDetail == request) wantedDetail = null else if (wantedDetail == null) {
            // The view no longer needs any detail.
            bitmap?.recycle()
            return
        }
        if (bitmap == null) return
        if (!current) {
            bitmap.recycle()
            return
        }
        detail?.bitmap?.recycle()
        detail = PageDetail(request, bitmap)
        invalidate()
    }

    private fun clearDetail() {
        wantedDetail = null
        detail?.bitmap?.recycle()
        detail = null
    }

    private fun PdfDetailRequest.boundsOn(page: RectF): RectF {
        val scaleX = page.width() / pageWidth
        val scaleY = page.height() / pageHeight
        return RectF(
            page.left + left * scaleX,
            page.top + top * scaleY,
            page.left + (left + width) * scaleX,
            page.top + (top + height) * scaleY,
        )
    }

    private fun followSwipe(dx: Float, dy: Float): Boolean {
        if (!sliding) {
            sliding = pageTurnSwipes && pageFollowsSwipe && ValueAnimator.areAnimatorsEnabled() &&
                viewport.zoom == 1f && bitmap?.let { maxPanX(it) <= 1f } == true &&
                abs(dx) > touchSlop && abs(dx) > abs(dy)
        }
        if (sliding) {
            slide = dx
            if (slideTarget() == null) slide = dx * EDGE_RESISTANCE
        }
        return sliding
    }

    private fun slideTarget(): NearbyPage? = if (slide < 0f) next else previous

    // A swiped page keeps moving from under the finger. Taps and pedals still turn at once.
    private fun continueSlideInto(file: File, index: Int) {
        val stride = width + pageGap
        val target = when {
            slide < 0f && next?.isPage(file, index) == true -> slide + stride
            slide > 0f && previous?.isPage(file, index) == true -> slide - stride
            else -> 0f
        }
        stopSlide()
        if (target == 0f) return
        slide = target
        outgoingScroll = bitmap?.let { if (pageFit == PageFit.WIDTH) viewport.panY - maxPanY(it) else 0f } ?: 0f
        animateSlideHome()
    }

    private fun animateSlideHome() {
        removeCallbacks(settleSlide)
        slideAnimator?.cancel()
        slideAnimator = ValueAnimator.ofFloat(slide, 0f).apply {
            duration = SLIDE_MS
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                slide = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopSlide() {
        removeCallbacks(settleSlide)
        slideAnimator?.cancel()
        slideAnimator = null
        sliding = false
        outgoingScroll = 0f
        if (slide == 0f) return
        slide = 0f
        invalidate()
    }

    private fun distance(first: NormalizedPoint, second: NormalizedPoint): Float = hypot(
        first.x - second.x,
        first.y - second.y,
    )

    private fun PageAnnotation.handleAt(
        point: NormalizedPoint,
        radius: Float,
    ): AnnotationHandle? {
        if (this is PlainTextAnnotation) return null
        val page = bitmap ?: return null
        return resizeHandles(page.width.toFloat(), page.height.toFloat()).minByOrNull { (_, handlePoint) ->
            distance(point, handlePoint)
        }?.takeIf { (_, handlePoint) -> distance(point, handlePoint) <= radius }?.key
    }

    private fun DrawingPreset.normalizedWidth(): Float = when (kind) {
        DrawingPresetKind.HIGHLIGHTER -> width.normalizedHighlighterWidth()
        DrawingPresetKind.PEN, DrawingPresetKind.MARKER -> width.normalizedAnnotationWidth()
    }

    private companion object {
        val STYLUS_TOOL_TYPES = setOf(MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER)
        const val PAGE_GAP_DP = 12f
        const val EDGE_RESISTANCE = 0.25f
        const val SLIDE_MS = 180L
        const val TURN_WAIT_MS = 120L
        const val RESIZE_SETTLE_MS = 200L
        const val MAX_PAGE_UPSCALE = 1.05f
    }
}
