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
    fun matchingBundleCanAcceptAKnownLeafUsingRealInference() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("deployed-leaf-", ".png", context.cacheDir)
        try {
            instrumentation.context.assets.open("ml_parity/class_00.png").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val result = InferencePipeline.getInstance(context).runPipelineFromUri(context, Uri.fromFile(file))
            assertNotNull("Model failed to initialize: ${result.message}", result.classification)
            assertTrue(result.message, result.classification is ClassificationResult.Accepted)
            assertEquals("Chili_Bacterial_Spot", result.predictionResult!!.className)
            assertTrue(result.predictionResult!!.confidence >= 0.8f)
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
        assertTrue("The recent uploaded leaf was rejected: ${result.message}", result.isSuccess)
        Log.i("ModelDeployment", "Recent user-upload result: ${result.predictionResult?.className} " +
            "score=${result.predictionResult?.confidence}")
        Unit
    }
}
