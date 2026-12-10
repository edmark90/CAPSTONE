package com.example.smartplantcare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.ML.DetectionResult
import com.example.smartplantcare.ML.DiseaseRepository
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.PredictionResult.PredictionResult
import com.example.smartplantcare.data.TreatmentPlan
import com.example.smartplantcare.data.TreatmentPlanRepository
import com.example.smartplantcare.ui.theme.screens.homescreen.plantidentify.DiseaseResultScreen
import com.example.smartplantcare.ui.theme.screens.resultscreen.ResultScreen
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScanResultSaveInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prediction = PredictionResult(0, "Chili_Bacterial_Spot", 0.876f)
    private val disease = DiseaseRepository.getDiseaseInfo(prediction.className)
    private val classification = ClassificationResult.Provisional(
        prediction, 0, prediction.className, prediction.confidence,
        "Chili_Cercospora_Leaf_Spot", 0.08f, 0.796f, 0.6f, 0.15f
    )

    @Test
    fun resultShowsConfidenceAndSavesPhotoAndExactScoresBeforeCompleting() {
        val repository = TreatmentPlanRepository(context)
        val saved = AtomicReference<TreatmentPlan?>(null)
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val bitmap = instrumentation.context.assets.open("ml_parity/class_00.png").use { BitmapFactory.decodeStream(it) }!!
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                    ResultScreen(prediction, disease, bitmap, classification, 101,
                        isProvisional = true, onBackClick = {}, onViewTreatmentPlan = {
                            calls.incrementAndGet()
                            gate.await()
                            saved.set(repository.saveScanResult(prediction, disease, bitmap))
                        })
                } } }
                compose.onNodeWithText("Confidence").assertExists()
                compose.onNodeWithText("87.6").assertExists()
                compose.onAllNodes(hasText("provisional", substring = true, ignoreCase = true)).assertCountEquals(0)
                compose.onAllNodes(hasText("unvalidated", substring = true, ignoreCase = true)).assertCountEquals(0)
                val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
                File(context.getExternalFilesDir(null), "scan-result-confidence.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
                compose.onNodeWithText("Save Result & View Care Guide").assertIsEnabled().performClick()
                compose.onNodeWithText("Saving...").assertIsNotEnabled().performClick()
                assertEquals(1, calls.get())
                assertNull(saved.get())
                gate.complete(Unit)
                compose.waitUntil(15000) { saved.get() != null }
                val plan = saved.get()!!
                val stored = runBlocking { repository.getPlan(plan.id) }!!
                assertEquals(prediction.className, stored.className)
                assertEquals(prediction.confidence, stored.confidence, 0f)
                assertEquals(disease.diseaseName, stored.diseaseName)
                assertFalse(stored.isHealthy)
                assertTrue(File(stored.imageUrl).isFile)
            }
        } finally {
            gate.complete(Unit)
            saved.get()?.let { runBlocking { repository.deletePlan(it.id) } }
            bitmap.recycle()
        }
    }

    @Test
    fun saveFailureKeepsTheResultVisibleAndAllowsRetry() {
        val calls = AtomicInteger()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                ResultScreen(prediction, disease, null, classification, 102,
                    isProvisional = true, onBackClick = {}, onViewTreatmentPlan = {
                        if (calls.incrementAndGet() == 1) throw IOException("Test save failure")
                    })
            } } }
            compose.onNodeWithText("Save Result & View Care Guide").performClick()
            compose.onNodeWithText("Couldn't save this result. Please try again.").assertExists()
            compose.onNodeWithText("Save Result & View Care Guide").assertIsEnabled().performClick()
            compose.onNodeWithText("Couldn't save this result. Please try again.").assertDoesNotExist()
            assertEquals(2, calls.get())
            compose.onNodeWithText("Confidence").assertExists()
        }
    }

    @Test
    fun alternativeResultScreenCanSaveAHealthyScanAndShowsConfidence() {
        val healthy = PredictionResult(3, "Chili_Healthy_Leaf", 0.912f)
        val repository = TreatmentPlanRepository(context)
        val saved = AtomicReference<TreatmentPlan?>(null)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                    DiseaseResultScreen(DetectionResult.ProvisionalPrediction(healthy),
                        onCaptureAnother = {}, onSaveResult = {
                            saved.set(repository.saveScanResult(healthy, DiseaseRepository.getDiseaseInfo(healthy.className)))
                        })
                } } }
                compose.onNodeWithText("Confidence").assertExists()
                compose.onAllNodes(hasText("provisional", substring = true, ignoreCase = true)).assertCountEquals(0)
                compose.onNodeWithText("Save Result").assertIsEnabled().performClick()
                compose.waitUntil(15000) { saved.get() != null }
                compose.onNodeWithText("Result Saved").assertIsNotEnabled()
                val stored = runBlocking { repository.getPlan(saved.get()!!.id) }!!
                assertTrue(stored.isHealthy)
                assertEquals(healthy.className, stored.className)
                assertEquals(healthy.confidence, stored.confidence, 0f)
            }
        } finally { saved.get()?.let { runBlocking { repository.deletePlan(it.id) } } }
    }
}
