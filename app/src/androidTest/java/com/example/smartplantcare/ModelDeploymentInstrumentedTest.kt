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
    fun enabledBundleAcceptsAKnownLeafThroughTheRealScanner() = runBlocking {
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
            val classification = result.classification as ClassificationResult.Accepted
            assertEquals("Chili_Bacterial_Spot", classification.top1ClassName)
            assertTrue(classification.top1Confidence >= 0.8f)
            assertTrue(result.isSuccess)
            assertEquals("Chili_Bacterial_Spot", result.predictionResult!!.className)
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
        assertTrue("The known cached upload should pass its existing score checks: ${result.message}", result.isSuccess)
        assertNotNull(result.predictionResult)
        Log.i("ModelDeployment", "Recent user-upload candidate: ${result.classification?.top1ClassName} " +
            "score=${result.classification?.top1Confidence}")
        Unit
    }
}
