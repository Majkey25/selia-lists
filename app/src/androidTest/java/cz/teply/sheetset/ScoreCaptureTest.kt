package cz.teply.sheetset

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import cz.teply.sheetset.ui.ScoreCapture
import cz.teply.sheetset.ui.SheetSetActions
import cz.teply.sheetset.ui.rememberScoreCapture
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ScoreCaptureTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var capture: ScoreCapture
    private lateinit var launched: Intent
    private var code = 0
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            code = requestCode
            launched = contract.createIntent(rule.activity, input)
        }
    }

    private fun setup(actions: SheetSetActions) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                capture = rememberScoreCapture(actions) {
                    Intent("com.majkeylab.scanit.action.SCAN_PDF").setPackage("com.majkeylab.scanit")
                }
            }
        }
    }

    @Test fun onlySuccessfulScannerResultsAddAScore() {
        val scans = mutableListOf<Uri>()
        setup(SheetSetActions(importScan = { scans.add(it) }))
        val pdf = Uri.parse("content://scanner/sheet.pdf")
        rule.runOnIdle {
            capture.scan()
            assertEquals("com.majkeylab.scanit", launched.`package`)
            registry.dispatchResult(code, Activity.RESULT_CANCELED, Intent().setData(pdf))
            assertTrue(scans.isEmpty())
            capture.scan()
            registry.dispatchResult(code, Activity.RESULT_OK, Intent().setData(pdf))
            assertEquals(listOf(pdf), scans)
        }
    }

    @Test fun cameraCancellationRemovesTheTemporaryPhoto() {
        var received = false
        setup(SheetSetActions(importPhotos = { _, _ -> received = true }))
        rule.runOnIdle {
            capture.camera()
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, launched.action)
            val image = requireNotNull(launched.extras?.get(MediaStore.EXTRA_OUTPUT) as? Uri)
            val file = File(rule.activity.cacheDir, "score-camera/${image.lastPathSegment}")
            assertTrue(file.isFile)
            registry.dispatchResult(code, Activity.RESULT_CANCELED, null)
            assertFalse(file.exists())
            assertFalse(received)
        }
    }
}
