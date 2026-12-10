package com.example.smartplantcare

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.ML.InferencePipeline
import com.example.smartplantcare.data.ClassificationResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModelDeploymentInstrumentedTest {
    @Test
    fun uncalibratedBundleReportsTheTopScoreWithoutConfirmingIt() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("deployed-leaf-", ".png", context.cacheDir)
        ScopedProvisionalSettings(context, enabled = false).use { try {
            instrumentation.context.assets.open("ml_parity/class_00.png").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val result = InferencePipeline.getInstance(context).runPipelineFromUri(context, Uri.fromFile(file))
            assertNotNull("Model failed to initialize: ${result.message}", result.classification)
            assertEquals("Chili_Bacterial_Spot", result.classification!!.top1ClassName)
            assertTrue(result.classification!!.top1Confidence >= 0.8f)
            // The export declares no independent camera calibration, so the score is
            // reported but never promoted to a confirmed diagnosis or care guide.
            assertTrue(result.classification is ClassificationResult.Rejected)
            assertEquals(com.example.smartplantcare.data.RejectedReason.UncalibratedModel,
                (result.classification as ClassificationResult.Rejected).reason)
            assertFalse(result.isSuccess)
            assertNull(result.predictionResult)
        } finally { file.delete() } }
    }

    @Test
    fun provisionalModeShowsNotebookScoresAndRespondsToSettingsWithoutReloading() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("provisional-leaf-", ".png", context.cacheDir)
        try {
            instrumentation.context.assets.open("ml_parity/class_00.png").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val pipeline = InferencePipeline.getInstance(context)
            val uri = Uri.fromFile(file)
            val provisional = ScopedProvisionalSettings(context, enabled = true).use {
                pipeline.runPipelineFromUri(context, uri)
            }
            assertTrue(provisional.classification is ClassificationResult.Provisional)
            assertFalse(provisional.isSuccess)
            assertTrue(provisional.isProvisional)
            assertTrue(provisional.hasPrediction)
            assertEquals("Chili_Bacterial_Spot", provisional.predictionResult!!.className)
            assertEquals(provisional.classification!!.top1Confidence, provisional.predictionResult!!.confidence, 0f)
            val rejected = ScopedProvisionalSettings(context, enabled = false).use {
                pipeline.runPipelineFromUri(context, uri)
            }
            assertTrue(rejected.classification is ClassificationResult.Rejected)
            assertFalse(rejected.hasPrediction)
            assertFalse(rejected.isProvisional)
            assertEquals(provisional.debugInfo["probabilities"], rejected.debugInfo["probabilities"])
            assertEquals(provisional.classification!!.top1ClassName, rejected.classification!!.top1ClassName)
            val weak = ScopedProvisionalSettings(context, enabled = true, confidence = 0.95f).use {
                // This notebook fixture's best score is below 95%; tightening the
                // setting must take effect on the already-created shared classifier.
                instrumentation.context.assets.open("ml_parity/class_07.png").use { source ->
                    file.outputStream().use { source.copyTo(it) }
                }
                pipeline.runPipelineFromUri(context, uri)
            }
            assertTrue(weak.classification is ClassificationResult.Rejected)
            assertFalse(weak.hasPrediction)
        } finally { file.delete() }
    }

    @Test
    fun recentUserUploadCanRunOnTheInstalledModel() = runBlocking {
        val name = InstrumentationRegistry.getArguments().getString("diagnosticCacheImage")
        assumeTrue("Optional user upload was not specified", name != null && name == File(name).name)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, name!!)
        assumeTrue("Specified cached upload is unavailable", file.isFile)
        val result = InferencePipeline.getInstance(context).runPipelineFromUri(context, Uri.fromFile(file))
        assertNotNull("The scanner did not start: ${result.message}", result.classification)
        assertEquals(result.hasPrediction, result.predictionResult != null)
        assertEquals(result.isSuccess, result.classification is ClassificationResult.Accepted)
        Log.i("ModelDeployment", "Recent user-upload candidate: ${result.classification?.top1ClassName} " +
            "score=${result.classification?.top1Confidence} accepted=${result.isSuccess}")
        Unit
    }
}
