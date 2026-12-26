package cz.teply.sheetset.ui

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cz.teply.sheetset.R
import cz.teply.sheetset.ReaderUiState
import cz.teply.sheetset.pdf.FULL_PAGE
import cz.teply.sheetset.pdf.MIN_CROP_SIZE
import cz.teply.sheetset.pdf.NormalizedRect
import cz.teply.sheetset.pdf.PageCrops
import cz.teply.sheetset.pdf.PdfPageLoader
import cz.teply.sheetset.pdf.PdfPageView
import kotlin.math.abs
import kotlin.math.roundToInt

private val cropSaver = listSaver<NormalizedRect, Float>(
    save = { listOf(it.left, it.top, it.right, it.bottom) },
    restore = { NormalizedRect(it[0], it[1], it[2], it[3]) },
)

@Composable
internal fun PageCropDialog(
    reader: ReaderUiState,
    loader: PdfPageLoader,
    onDismiss: () -> Unit,
    onApply: (PageCrops) -> Unit,
) {
    val index = reader.pageIndex
    val crops = reader.annotations.crops
    var crop by rememberSaveable(reader.score.id, index, stateSaver = cropSaver) { mutableStateOf(crops[index]) }
    var all by rememberSaveable(reader.score.id, index) { mutableStateOf(false) }
    var page by remember(reader.score.id, index) { mutableStateOf<RectF?>(null) }
    var failed by remember { mutableStateOf(false) }
    val inset = 20.dp
    val insetPx = with(LocalDensity.current) { inset.roundToPx().toFloat() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close_24), stringResource(R.string.cancel))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.crop_page), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.page_position, index + 1, reader.score.pageCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        enabled = page != null && !failed,
                        onClick = { onApply(if (all) PageCrops(crop) else crops.withPage(index, crop)) },
                    ) { Text(stringResource(R.string.apply)) }
                }
                Surface(Modifier.weight(1f).fillMaxWidth(), color = Color(0xFF121212)) {
                    Box {
                        AndroidView(
                            modifier = Modifier.fillMaxSize().padding(inset),
                            factory = { PdfPageView(it, loader) },
                            update = { view ->
                                view.annotations = reader.annotations.pages[index].orEmpty()
                                view.onPageBoundsChanged = { bounds ->
                                    page = bounds?.apply { offset(insetPx, insetPx) }
                                }
                                view.onRenderError = { failed = true }
                                view.showPage(reader.file, index, zoom = 1f)
                            },
                        )
                        page?.let { bounds ->
                            CropOverlay(bounds, crop) { crop = it }
                        }
                    }
                }
                Text(
                    stringResource(if (failed) R.string.action_failed else R.string.crop_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (reader.score.pageCount > 1) {
                        Row(
                            Modifier.weight(1f).toggleable(all, role = Role.Checkbox, onValueChange = { all = it })
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(all, onCheckedChange = null)
                            Text(stringResource(R.string.crop_all), Modifier.padding(start = 8.dp))
                        }
                    } else Spacer(Modifier.weight(1f))
                    TextButton(onClick = { crop = FULL_PAGE }, enabled = crop != FULL_PAGE) {
                        Text(stringResource(R.string.crop_reset))
                    }
                }
            }
        }
    }
}

private fun NormalizedRect.onPage(page: RectF) = Rect(
    page.left + left * page.width(), page.top + top * page.height(),
    page.left + right * page.width(), page.top + bottom * page.height(),
)

@Composable
private fun CropOverlay(page: RectF, crop: NormalizedRect, update: (NormalizedRect) -> Unit) {
    val box = crop.onPage(page)
    val color = Color.White
    val current by rememberUpdatedState(crop)
    Canvas(
        Modifier.fillMaxSize().testTag("crop-overlay").pointerInput(page) {
            var horizontal = 0
            var vertical = 0
            var start = FULL_PAGE
            var delta = Offset.Zero
            val radius = 28.dp.toPx()
            fun edge(low: Float, high: Float, touch: Float): Int = when {
                abs(low - touch) > radius && abs(high - touch) > radius -> 0
                abs(low - touch) < abs(high - touch) -> -1
                else -> 1
            }
            detectDragGestures(
                onDragStart = { point ->
                    start = current
                    delta = Offset.Zero
                    val bounds = start.onPage(page)
                    horizontal = edge(bounds.left, bounds.right, point.x)
                    vertical = edge(bounds.top, bounds.bottom, point.y)
                },
            ) { change, amount ->
                change.consume()
                delta += amount
                update(start.dragCrop(horizontal, vertical, delta.x / page.width(), delta.y / page.height()))
            }
        },
    ) {
        clipRect(box.left, box.top, box.right, box.bottom, ClipOp.Difference) {
            drawRect(Color.Black.copy(alpha = 0.62f))
        }
        drawRect(Color.Black, box.topLeft, box.size, style = Stroke(3.dp.toPx()))
        drawRect(color, box.topLeft, box.size, style = Stroke(1.5.dp.toPx()))
        for (center in listOf(
            box.topLeft, box.topRight, box.bottomRight, box.bottomLeft,
            box.centerLeft, box.centerRight, box.topCenter, box.bottomCenter,
        )) {
            val radius = if (center.x == box.center.x || center.y == box.center.y) 5.dp.toPx() else 8.dp.toPx()
            drawCircle(Color.Black, radius + 1.dp.toPx(), center)
            drawCircle(color, radius, center)
        }
    }
    MarginHandle(R.string.crop_left, box.centerLeft, crop.left, crop.right - MIN_CROP_SIZE) {
        update(crop.copy(left = it))
    }
    MarginHandle(R.string.crop_top, box.topCenter, crop.top, crop.bottom - MIN_CROP_SIZE) {
        update(crop.copy(top = it))
    }
    MarginHandle(R.string.crop_right, box.centerRight, 1f - crop.right, 1f - crop.left - MIN_CROP_SIZE) {
        update(crop.copy(right = 1f - it))
    }
    MarginHandle(R.string.crop_bottom, box.bottomCenter, 1f - crop.bottom, 1f - crop.top - MIN_CROP_SIZE) {
        update(crop.copy(bottom = 1f - it))
    }
}

// TalkBack and keyboard users can adjust each margin independently of drag gestures.
@Composable
private fun MarginHandle(label: Int, center: Offset, value: Float, maximum: Float, onChange: (Float) -> Unit) {
    val name = stringResource(label)
    val range = 0f..maximum.coerceAtLeast(0f)
    Spacer(
        Modifier.offset {
            val radius = 24.dp.roundToPx()
            IntOffset(center.x.roundToInt() - radius, center.y.roundToInt() - radius)
        }.size(48.dp).semantics {
            contentDescription = name
            stateDescription = "${(value * 100).roundToInt()}%"
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
            setProgress { requested -> onChange(requested.coerceIn(range)); true }
        }.onKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
            val delta = when (it.key) {
                Key.DirectionLeft, Key.DirectionDown -> -0.01f
                Key.DirectionRight, Key.DirectionUp -> 0.01f
                else -> return@onKeyEvent false
            }
            onChange((value + delta).coerceIn(range))
            true
        }.focusable(),
    )
}

internal fun NormalizedRect.dragCrop(horizontal: Int, vertical: Int, dx: Float, dy: Float): NormalizedRect {
    if (horizontal == 0 && vertical == 0) {
        val x = dx.coerceIn(-left, 1f - right)
        val y = dy.coerceIn(-top, 1f - bottom)
        return NormalizedRect(left + x, top + y, right + x, bottom + y)
    }
    return NormalizedRect(
        if (horizontal < 0) (left + dx).coerceIn(0f, (right - MIN_CROP_SIZE).coerceAtLeast(0f)) else left,
        if (vertical < 0) (top + dy).coerceIn(0f, (bottom - MIN_CROP_SIZE).coerceAtLeast(0f)) else top,
        if (horizontal > 0) (right + dx).coerceIn((left + MIN_CROP_SIZE).coerceAtMost(1f), 1f) else right,
        if (vertical > 0) (bottom + dy).coerceIn((top + MIN_CROP_SIZE).coerceAtMost(1f), 1f) else bottom,
    )
}
