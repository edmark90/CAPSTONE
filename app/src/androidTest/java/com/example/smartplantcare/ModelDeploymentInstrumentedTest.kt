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
    fun bundledModelRemainsProvisionalAndIgnoresOldSettings() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("provisional-leaf-", ".png", context.cacheDir)
        try {
            instrumentation.context.assets.open("ml_parity/class_00.png").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val pipeline = InferencePipeline.getInstance(context)
            val uri = Uri.fromFile(file)
            val before = pipeline.runPipelineFromUri(context, uri)
            val after = ScopedLegacyScanPreferences(context, enabled = false, confidence = 0.95f, margin = 0.50f).use {
                pipeline.runPipelineFromUri(context, uri)
            }
            for (result in listOf(before, after)) {
                val estimate = result.classification as ClassificationResult.Provisional
                assertFalse(result.isSuccess)
                assertTrue(result.hasPrediction)
                assertEquals("Chili_Bacterial_Spot", result.predictionResult!!.className)
                assertTrue(estimate.top1Confidence >= 0.8f)
                assertEquals(0.50f, estimate.confidenceThreshold, 0f)
                assertEquals(0.15f, estimate.marginThreshold, 0f)
            }
            assertEquals(before.debugInfo["probabilities"], after.debugInfo["probabilities"])
        } finally {
            file.delete()
        }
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
