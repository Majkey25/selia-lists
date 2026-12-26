package cz.teply.sheetset.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import cz.teply.sheetset.R
import cz.teply.sheetset.pdf.MAX_PHOTOS
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ScoreCapture(
    val seliaScan: Boolean,
    val scan: () -> Unit,
    val camera: () -> Unit,
    val gallery: () -> Unit,
)

internal fun Context.scanIntent(): Intent? {
    for (appId in listOf("com.majkeylab.scanit", "com.majkeylab.scanit.github")) {
        val intent = Intent("com.majkeylab.scanit.action.SCAN_PDF").setPackage(appId)
        if (intent.resolveActivity(packageManager) != null) return intent
    }
    return null
}

private fun Context.photoUri(file: File) = FileProvider.getUriForFile(this, "$packageName.files", file)

@Composable
internal fun rememberScoreCapture(
    actions: SheetSetActions,
    libraryActive: Boolean = true,
    findScanner: (Context) -> Intent? = { it.scanIntent() },
): ScoreCapture {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingScan by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(libraryActive) {
        if (!libraryActive) pendingScan = null
    }
    DisposableEffect(Unit) { onDispose { pendingScan = null } }
    val restoredPhoto = pendingPhoto
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            // A killed camera activity or process may never deliver a result.
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            fun prune(dir: File, prefix: String, extension: String) {
                dir.listFiles()?.forEach { file ->
                    if (file.name.startsWith(prefix) && file.extension == extension &&
                        file.absolutePath != restoredPhoto && file.lastModified() in 1 until cutoff
                    ) file.delete()
                }
            }
            prune(File(context.cacheDir, "score-camera"), "photo-", "jpg")
            prune(context.cacheDir, "photo-score-", "pdf")
        }
    }

    fun fail(message: Int = R.string.action_failed) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingPhoto?.let(::File)
        pendingPhoto = null
        if (file != null) {
            if (success && file.length() > 0) actions.importPhotos(listOf(context.photoUri(file)), file)
            else {
                file.delete()
                if (success) fail()
            }
        }
    }
    val gallery = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS),
    ) { photos ->
        when {
            photos.size > MAX_PHOTOS -> fail(R.string.photo_limit)
            photos.any { it.scheme != "content" } -> fail()
            photos.isNotEmpty() -> actions.importPhotos(photos, null)
        }
    }
    val selia = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null && uri.scheme == "content") actions.importScan(uri) else fail()
        }
    }
    val builtIn = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = runCatching { GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf?.uri }
                .getOrNull()
            if (uri != null) actions.importScan(uri) else fail()
        } else if (result.data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) == true) {
            fail(R.string.scan_unavailable)
        }
    }

    // Older SeliaScan releases only have a launcher. Use the same on-device scanner
    // directly so the score still returns to this library.
    fun startScanner() {
        if (pendingScan != null || activity == null) return
        val intent = findScanner(context)
        if (intent != null && runCatching { selia.launch(intent) }.isSuccess) return
        val request = Any()
        pendingScan = request
        try {
            val options = GmsDocumentScannerOptions.Builder()
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .setGalleryImportAllowed(true)
                .build()
            GmsDocumentScanning.getClient(options).getStartScanIntent(activity).addOnCompleteListener { task ->
                if (pendingScan !== request) return@addOnCompleteListener
                pendingScan = null
                if (lifecycle.currentState != Lifecycle.State.RESUMED || activity.isFinishing) {
                    return@addOnCompleteListener
                }
                runCatching { builtIn.launch(IntentSenderRequest.Builder(task.result).build()) }
                    .onFailure { fail(R.string.scan_unavailable) }
            }
        } catch (_: Exception) {
            pendingScan = null
            fail(R.string.scan_unavailable)
        }
    }

    return ScoreCapture(
        seliaScan = remember(context) { findScanner(context) != null },
        scan = ::startScanner,
        camera = {
            pendingScan = null
            if (pendingPhoto == null) {
                try {
                    val dir = File(context.cacheDir, "score-camera").apply { mkdirs() }
                    val file = File.createTempFile("photo-", ".jpg", dir)
                    pendingPhoto = file.absolutePath
                    camera.launch(context.photoUri(file))
                } catch (_: Exception) {
                    pendingPhoto?.let { File(it).delete() }
                    pendingPhoto = null
                    fail(R.string.camera_unavailable)
                }
            }
        },
        gallery = {
            pendingScan = null
            try {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: Exception) {
                fail()
            }
        },
    )
}
