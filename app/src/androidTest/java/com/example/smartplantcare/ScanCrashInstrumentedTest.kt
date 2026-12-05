package com.example.smartplantcare

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsEnabled
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.ML.ImageProcessor
import com.example.smartplantcare.ML.InferencePipeline
import com.example.smartplantcare.data.ClassificationMessages
import com.example.smartplantcare.ui.theme.screens.homescreen.CameraScreen
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScanCrashInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun awaitCompletedScan(accepted: AtomicBoolean) {
        compose.waitUntil(30000) {
            accepted.get() || listOf("Uncertain result", "Check image").any { title ->
                compose.onAllNodes(androidx.compose.ui.test.hasText(title)).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun largePhoto(): File = File.createTempFile("large-scan-test-", ".jpg", context.cacheDir).also { file ->
        instrumentation.context.assets.open("ml_crash/large_leaf.jpg").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    @Test
    fun largeCameraFileAndGalleryStayBoundedAcrossRepeatedScans() = runBlocking {
        val file = largePhoto()
        try {
            repeat(4) {
                val bitmap = ImageProcessor.loadBitmapFromFile(file)!!
                try {
                    assertTrue(bitmap.width <= ImageProcessor.MAX_DECODE_EDGE)
                    assertTrue(bitmap.height <= ImageProcessor.MAX_DECODE_EDGE)
                    assertTrue(bitmap.allocationByteCount <= 1600 * 1600 * 4)
                    val result = InferencePipeline.getInstance(context).runPipeline(bitmap)
                    assertNotNull("Model initialization/inference failed: ${result.message}", result.classification)
                    assertEquals(22, (result.debugInfo["probabilities"] as List<*>).size)
                } finally { bitmap.recycle() }
                val gallery = InferencePipeline.getInstance(context).runPipelineFromUri(context, Uri.fromFile(file))
                assertNotNull(gallery.classification)
            }
        } finally { file.delete() }
    }

    @Test
    fun corruptImageReportsFailureAndDoesNotBreakTheNextScan() = runBlocking {
        val bad = File.createTempFile("corrupt-scan-", ".jpg", context.cacheDir)
        val good = largePhoto()
        try {
            bad.writeText("This is not an image")
            val pipeline = InferencePipeline.getInstance(context)
            assertFalse(pipeline.runPipelineFromUri(context, Uri.fromFile(bad)).isSuccess)
            assertNotNull(pipeline.runPipelineFromUri(context, Uri.fromFile(good)).classification)
        } finally { bad.delete(); good.delete() }
    }

    @Test
    fun uploading108MegapixelPhotoRendersScanningAndReturnsWithoutCrashing() {
        val file = largePhoto()
        val accepted = AtomicBoolean(false)
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.CAMERA")
            .close()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                                        options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                            CameraScreen(onAnalyzePhoto = { _, _, _, _, _ -> accepted.set(true); true })
                        }
                    }
                }
                compose.onNodeWithContentDescription("Gallery").performClick()
                awaitCompletedScan(accepted)
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                assertNotNull(screenshot)
                screenshot!!.recycle()
            }
        } finally { file.delete() }
    }

    @Test
    fun actualCameraCaptureReturnsToAnUsableScreen() {
        val accepted = AtomicBoolean(false)
        instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.CAMERA").close()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                CameraScreen(onAnalyzePhoto = { _, _, _, _, _ -> accepted.set(true); true })
            } }
            compose.waitUntil(20000) {
                runCatching { compose.onNodeWithContentDescription("Capture").assertIsEnabled(); true }.getOrDefault(false)
            }
            compose.onNodeWithContentDescription("Capture").performClick()
            awaitCompletedScan(accepted)
            if (!accepted.get()) compose.onNodeWithText("Try Again").performClick()
            compose.onNodeWithContentDescription("Gallery").assertExists()
        }
    }
}
