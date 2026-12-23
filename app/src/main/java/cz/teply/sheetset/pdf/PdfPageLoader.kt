package cz.teply.sheetset.pdf

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.core.content.getSystemService
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Renders PDF pages for the reader's views and keeps the nearby ones ready.
 *
 * All state belongs to the main thread. The worker receives one task at a time, so the page the
 * musician turned to is always next, ahead of zoom detail and pages prepared in advance.
 * [cacheBytes] covers whole pages. Each zoomed view holds one more screen of detail, two while it changes.
 */
internal class PdfPageLoader(
    private val cacheBytes: Long,
) : AutoCloseable {
    constructor(context: Context) : this(pageCacheBytes(context))

    interface Client {
        /** The page this client cannot show yet. */
        val wantedPage: PdfPageRequest?

        /** The page this client draws. Its bitmap is never recycled. */
        val shownPage: RenderedPdfPage?

        /** Pages worth preparing, most likely first. */
        val nearbyPages: List<PdfPageRequest>
        val wantedDetail: PdfDetailRequest?

        /** Clears [wantedPage]. A null page could not be rendered. */
        fun onPageLoaded(page: RenderedPdfPage?)

        /** Clears [wantedDetail] when it still equals [request]. The client owns the bitmap. */
        fun onDetailLoaded(request: PdfDetailRequest, bitmap: Bitmap?)
    }

    private class Worker {
        val renderer = PdfPageRenderer()
        val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "pdf-pages") }
    }

    /** Leaves room for the shown page and both neighbors. */
    val maxPagePixels = (cacheBytes / 3 / 4).coerceAtMost(MAX_PAGE_RASTER_PIXELS.toLong()).toInt()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val clients = LinkedHashSet<Client>()
    private val pages = LinkedHashMap<PdfPageRequest, RenderedPdfPage>(16, 0.75f, true)
    // Nearby pages that failed or did not fit. Turning to one still tries again.
    private val skipped = HashSet<PdfPageRequest>()
    private var worker: Worker? = null
    private var busy = false

    val isIdle: Boolean get() = !busy

    /** Size of the page shown last, so a page still rendering can show paper instead of a dark flash. */
    var paperSize: PdfPageRasterSize? = null

    /** While false, only the shown pages stay in memory. */
    var preparesPages = true
        set(value) {
            if (field == value) return
            field = value
            update()
        }

    fun add(client: Client) {
        clients += client
    }

    fun remove(client: Client) {
        clients -= client
        update()
    }

    fun cached(request: PdfPageRequest): RenderedPdfPage? = pages[request]

    /** Any resolution of a page, best first. It fills the screen until the exact one is ready. */
    fun cachedAtAnySize(source: PdfSource, index: Int): RenderedPdfPage? = pages.entries
        .filter { it.key.index == index && it.key.source == source }
        .maxByOrNull { it.value.bytes }?.value

    /** Call after anything a client reports has changed. */
    fun update() {
        trim()
        if (busy) return
        val visible = clients.firstNotNullOfOrNull { it.wantedPage }
        if (visible != null) return renderPage(visible, Long.MAX_VALUE)
        for (client in clients) {
            val detail = client.wantedDetail
            if (detail != null) return renderDetail(client, detail)
        }
        val nearby = nearbyPages()
        skipped.retainAll(nearby)
        val next = nearby.firstOrNull { it !in pages && it !in skipped } ?: return
        renderPage(next, cacheBytes - keptPages(nearby).sumOf { it.bytes.toLong() })
    }

    private fun renderPage(request: PdfPageRequest, byteLimit: Long) = runTask(
        work = { it.render(request, maxPagePixels, byteLimit) },
        discard = { it.bitmap.recycle() },
    ) { page ->
        if (page != null) pages[request] = page
        val waiting = clients.filter { it.wantedPage == request }
        if (page == null && (waiting.isEmpty() || byteLimit != Long.MAX_VALUE)) {
            // A page turned to while its limited preparation ran gets a full attempt next.
            skipped += request
        } else {
            waiting.forEach { it.onPageLoaded(page) }
        }
    }

    private fun renderDetail(client: Client, request: PdfDetailRequest) = runTask(
        work = { it.renderDetail(request) },
        discard = Bitmap::recycle,
    ) { bitmap ->
        if (client in clients) client.onDetailLoaded(request, bitmap) else bitmap?.recycle()
    }

    private fun <T : Any> runTask(work: (PdfPageRenderer) -> T?, discard: (T) -> Unit, finish: (T?) -> Unit) {
        val current = worker ?: Worker().also { worker = it }
        busy = true
        current.executor.execute {
            val result = try {
                work(current.renderer)
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            mainHandler.post {
                if (worker !== current) {
                    result?.let(discard)
                } else {
                    busy = false
                    finish(result)
                    update()
                }
            }
        }
    }

    // Interleave both sides of a spread: every client's next page, then every previous one.
    private fun nearbyPages(): List<PdfPageRequest> {
        if (!preparesPages) return emptyList()
        val lists = clients.map { it.nearbyPages }
        return (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { rank -> lists.mapNotNull { it.getOrNull(rank) } }
            .distinct()
    }

    private fun shownPages(): MutableSet<RenderedPdfPage> =
        clients.mapNotNullTo(Collections.newSetFromMap(IdentityHashMap())) { it.shownPage }

    private fun keptPages(nearby: List<PdfPageRequest>): Set<RenderedPdfPage> =
        nearby.mapNotNullTo(shownPages()) { pages[it] }

    private fun trim() {
        val limit = if (preparesPages) cacheBytes else 0
        var bytes = pages.values.sumOf { it.bytes.toLong() }
        if (bytes <= limit) return
        val kept = keptPages(nearbyPages())
        val oldestFirst = pages.entries.iterator()
        while (bytes > limit && oldestFirst.hasNext()) {
            val page = oldestFirst.next().value
            if (page in kept) continue
            oldestFirst.remove()
            bytes -= page.bytes
            page.bitmap.recycle()
        }
    }

    /** Releases every document and page. A later request starts again. */
    override fun close() {
        val shown = shownPages()
        pages.values.forEach { if (it !in shown) it.bitmap.recycle() }
        pages.clear()
        skipped.clear()
        worker?.let { closing ->
            closing.executor.execute(closing.renderer::close)
            closing.executor.shutdown()
        }
        worker = null
        busy = false
    }
}

private fun pageCacheBytes(context: Context): Long {
    val manager = context.getSystemService<ActivityManager>()
    val megabytes = when {
        manager == null || manager.isLowRamDevice -> 24
        else -> (manager.memoryClass / 4).coerceIn(32, 96)
    }
    return megabytes * 1024L * 1024L
}
