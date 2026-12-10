package com.example.smartplantcare

import com.example.smartplantcare.ML.DetectionResult
import com.example.smartplantcare.ML.LeafClassifier
import com.example.smartplantcare.ML.ModelConfig
import com.example.smartplantcare.ML.PlantType
import com.example.smartplantcare.ML.ProvisionalMode
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.RejectedReason
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * Exercises the app-side provisional path. No real model is loaded here: these are
 * score-level checks that the provisional estimate never becomes a validated result.
 */
class ProvisionalInferenceTest {
    private val labels: Map<Int, String> = run {
        val file = listOf(
            File("src/main/assets/class_mapping.json"),
            File("app/src/main/assets/class_mapping.json")
        ).first { it.isFile }
        JsonParser.parseString(file.readText()).asJsonObject.entrySet()
            .associate { (index, label) -> index.toInt() to label.asString }
    }

    private fun scores(vararg pairs: Pair<Int, Float>): FloatArray {
        val p = FloatArray(ModelConfig.NUM_CLASSES)
        var used = 0f
        for ((index, value) in pairs) {
            p[index] = value
            used += value
        }
        val remainder = (1f - used) / (ModelConfig.NUM_CLASSES - pairs.size)
        for (i in p.indices) if (p[i] == 0f) p[i] = remainder
        return p
    }

    private fun provisional(
        p: FloatArray,
        confidence: Float = ProvisionalMode.DEFAULT_CONFIDENCE,
        margin: Float = ProvisionalMode.DEFAULT_MARGIN
    ) = LeafClassifier.classifyProbabilities(
        p, labels,
        confidenceThresholds = null, marginThresholds = null,
        acceptanceEnabled = false, probabilitySumTolerance = 0.03f,
        provisionalEnabled = true,
        provisionalConfidenceThreshold = confidence,
        provisionalMarginThreshold = margin
    )

    @Test
    fun healthyPlantIsShownProvisionallyWithCorrectCrop() {
        val result = provisional(scores(3 to 0.9f))
        assertTrue(result.isProvisional)
        assertFalse(result.isAccepted)
        assertEquals("Chili_Healthy_Leaf", result.prediction!!.className)
        assertEquals(0.9f, result.prediction!!.confidence, 1e-6f)
        assertEquals(3, result.top1Index)
        val detection = DetectionResult.fromClassification(result.classification, result.message)
        assertTrue(detection is DetectionResult.ProvisionalPrediction)
        assertFalse(detection.isSuccess)
        assertTrue(detection.isPlantIdentified)
        assertEquals(PlantType.CHILI, detection.plantTypeOrNull)
        assertTrue(result.message.contains("Not a validated diagnosis"))
    }

    @Test
    fun diseasedPlantIsShownProvisionallyWithCorrectClassAndCrop() {
        val result = provisional(scores(12 to 0.88f))
        assertTrue(result.isProvisional)
        assertEquals("Tomato_Bacterial_spot", result.prediction!!.className)
        val detection = DetectionResult.fromClassification(result.classification, result.message)
        assertEquals(PlantType.TOMATO, detection.plantTypeOrNull)
        assertEquals("Tomato_Bacterial_spot", detection.extractDiseasePrediction()!!.className)
    }

    @Test
    fun lowConfidenceScoresStayRejectedAndExposeNoPrediction() {
        val result = provisional(scores(12 to 0.45f, 13 to 0.20f))
        assertFalse(result.isProvisional)
        assertTrue(result.classification is ClassificationResult.Rejected)
        assertEquals(RejectedReason.LowConfidence, (result.classification as ClassificationResult.Rejected).reason)
        assertNull(result.prediction)
        val detection = DetectionResult.fromClassification(result.classification, result.message)
        assertTrue(detection is DetectionResult.DiseaseRejected)
        assertNull(detection.extractDiseasePrediction())
    }

    @Test
    fun ambiguousTopTwoClassesStayRejectedOnMargin() {
        // A tighter margin cutoff makes the margin branch reachable at this score.
        val result = provisional(scores(12 to 0.62f, 13 to 0.36f), margin = 0.40f)
        assertEquals(RejectedReason.LowMargin, (result.classification as ClassificationResult.Rejected).reason)
        assertNull(result.prediction)
        assertTrue(result.message.contains("not a validated diagnosis", ignoreCase = true))
    }

    @Test
    fun uniformAndTiedOutputsAreNeverPresentedAsEstimates() {
        assertEquals(RejectedReason.LowConfidence,
            (provisional(FloatArray(ModelConfig.NUM_CLASSES) { 1f / ModelConfig.NUM_CLASSES })
                .classification as ClassificationResult.Rejected).reason)
        val tied = FloatArray(ModelConfig.NUM_CLASSES)
        tied[7] = 0.5f
        tied[21] = 0.5f
        assertEquals(RejectedReason.LowConfidence,
            (provisional(tied).classification as ClassificationResult.Rejected).reason)
    }

    @Test
    fun invalidOutputsCannotBecomeProvisionalEstimates() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f)) {
            val p = scores(12 to 0.9f).also { it[21] = bad }
            assertEquals(RejectedReason.UnknownLeaf,
                (provisional(p).classification as ClassificationResult.Rejected).reason)
        }
        for (size in listOf(0, 1, 21, 23)) {
            assertEquals(RejectedReason.UnknownLeaf,
                (provisional(FloatArray(size)).classification as ClassificationResult.Rejected).reason)
        }
        // Not a softmax vector.
        assertEquals(RejectedReason.UnknownLeaf,
            (provisional(FloatArray(ModelConfig.NUM_CLASSES) { 0.1f })
                .classification as ClassificationResult.Rejected).reason)
    }

    @Test
    fun provisionalModeCanBeDisabledWithoutChangingScores() {
        val p = scores(21 to 0.95f)
        val original = p.copyOf()
        val result = LeafClassifier.classifyProbabilities(
            p, labels, acceptanceEnabled = false, provisionalEnabled = false
        )
        assertEquals(RejectedReason.UncalibratedModel,
            (result.classification as ClassificationResult.Rejected).reason)
        assertNull(result.prediction)
        assertArrayEquals(original, p, 0f)
    }

    @Test
    fun validatedAcceptanceStillTakesPrecedenceOverProvisionalMode() {
        val confidence = FloatArray(ModelConfig.NUM_CLASSES) { 0.80f }
        val margin = FloatArray(ModelConfig.NUM_CLASSES) { 0.15f }
        val accepted = LeafClassifier.classifyProbabilities(
            scores(12 to 0.90f), labels, confidence, margin,
            acceptanceEnabled = true, provisionalEnabled = true
        )
        assertTrue("A calibrated pass must stay a validated diagnosis", accepted.isAccepted)
        assertFalse(accepted.isProvisional)
        val rejected = LeafClassifier.classifyProbabilities(
            scores(12 to 0.70f), labels, confidence, margin,
            acceptanceEnabled = true, provisionalEnabled = true
        )
        assertFalse("A calibrated failure must not silently become provisional", rejected.isProvisional)
        assertFalse(rejected.isAccepted)
        assertEquals(RejectedReason.LowConfidence,
            (rejected.classification as ClassificationResult.Rejected).reason)
    }

    @Test
    fun provisionalThresholdsAreInclusiveAndValidated() {
        val atBoundary = provisional(scores(12 to 0.75f), confidence = 0.75f, margin = 0.15f)
        assertTrue(atBoundary.isProvisional)
        // Non-finite or out-of-range provisional cutoffs disable the provisional path.
        for (bad in listOf(Float.NaN, -1f, 2f)) {
            val result = provisional(scores(12 to 0.9f), confidence = bad)
            assertFalse(result.isProvisional)
        }
    }
}
