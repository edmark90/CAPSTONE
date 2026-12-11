package com.example.smartplantcare

import com.example.smartplantcare.ML.AIConfig
import com.example.smartplantcare.ML.DetectionResult
import com.example.smartplantcare.ML.DiseaseRepository
import com.example.smartplantcare.ML.LeafClassifier
import com.example.smartplantcare.ML.ModelConfig
import com.example.smartplantcare.ML.PlantType
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.RejectedReason
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SingleModelInferenceTest {
    private val labels: Map<Int, String> = run {
        val file = listOf(
            File("src/main/assets/class_mapping.json"),
            File("app/src/main/assets/class_mapping.json")
        ).first { it.isFile }
        JsonParser.parseString(file.readText()).asJsonObject.entrySet()
            .associate { (index, label) -> index.toInt() to label.asString }
    }

    @Test
    fun all22ClassesKeepTheirLabelsCropAndTreatmentLookup() {
        assertEquals((0 until ModelConfig.NUM_CLASSES).toSet(), labels.keys)
        assertEquals(labels.values.toSet(), DiseaseRepository.getAllSupportedKeys())
        for ((index, label) in labels) {
            val probabilities = FloatArray(ModelConfig.NUM_CLASSES)
            probabilities[index] = 0.9f
            probabilities[(index + 1) % ModelConfig.NUM_CLASSES] = 0.1f
            val result = LeafClassifier.classifyProbabilities(probabilities, labels)
            assertTrue("Class $label must remain accepted", result.isAccepted)
            assertEquals(index, result.prediction!!.classIndex)
            assertEquals(label, result.prediction!!.className)
            assertEquals(0.9f, result.prediction!!.confidence, 0.00001f)

            val detection = DetectionResult.fromClassification(result.classification, result.message)
            assertTrue(detection.isSuccess)
            assertTrue(detection.isPlantIdentified)
            val accepted = detection as DetectionResult.DiseaseAccepted
            assertEquals(label.substringBefore('_'), accepted.plantType.getDisplayName())
            assertEquals(result.prediction, detection.extractDiseasePrediction())
            assertFalse(DiseaseRepository.getDiseaseInfo(label).diseaseName.contains("Unrecognized"))
        }
    }

    @Test
    fun healthyClassesStillMapToTheCorrectCrop() {
        assertEquals("Chili_Healthy_Leaf", labels[3])
        assertEquals("Eggplant_Healthy Leaf", labels[7])
        assertEquals("Tomato_healthy", labels[21])
        assertEquals(PlantType.CHILI, PlantType.fromDiseaseClassIndex(3))
        assertEquals(PlantType.EGGPLANT, PlantType.fromDiseaseClassIndex(7))
        assertEquals(PlantType.TOMATO, PlantType.fromDiseaseClassIndex(21))
        assertEquals(PlantType.UNKNOWN, PlantType.fromDiseaseClassIndex(-1))
        assertEquals(PlantType.UNKNOWN, PlantType.fromDiseaseClassIndex(22))
    }

    @Test
    fun globalWinnerKeepsRawConfidenceWithoutPlantFiltering() {
        val probabilities = FloatArray(22)
        probabilities[0] = 0.4f
        probabilities[6] = 0.1f
        probabilities[12] = 0.3f
        probabilities[15] = 0.2f
        val original = probabilities.copyOf()
        val result = LeafClassifier.classifyProbabilities(probabilities, labels)
        assertRejected(result, RejectedReason.LowConfidence)
        assertEquals(0, result.top1Index)
        assertEquals(0.4f, result.top1Confidence, 0.00001f)
        assertEquals(0.3f, result.top2Confidence, 0.00001f)
        assertArrayEquals(original, result.probabilities, 0f)
        assertArrayEquals(original, probabilities, 0f)
    }

    @Test
    fun weakPredictionIsRejectedWithoutInflatingItsScore() {
        val probabilities = FloatArray(22) { 0.02f }
        probabilities[12] = 0.45f
        probabilities[13] = 0.15f
        val result = LeafClassifier.classifyProbabilities(probabilities, labels)
        assertRejected(result, RejectedReason.LowConfidence)
        assertEquals(0.45f, result.top1Confidence, 0f)
    }

    @Test
    fun ambiguityAcrossDifferentCropsStillRejects() {
        val probabilities = FloatArray(22)
        probabilities[0] = 0.46f
        probabilities[12] = 0.45f
        probabilities[6] = 0.09f
        assertRejected(LeafClassifier.classifyProbabilities(probabilities, labels), RejectedReason.LowConfidence)
    }

    @Test
    fun uniformAndTiedOutputsCannotCreateAcceptedResults() {
        assertRejected(
            LeafClassifier.classifyProbabilities(FloatArray(22) { 1f / 22f }, labels),
            RejectedReason.LowConfidence
        )
        val tied = FloatArray(22)
        tied[7] = 0.5f
        tied[21] = 0.5f
        assertRejected(LeafClassifier.classifyProbabilities(tied, labels), RejectedReason.LowMargin)
        assertRejected(
            LeafClassifier.classifyProbabilities(FloatArray(22), labels),
            RejectedReason.UnknownLeaf
        )
    }

    @Test
    fun confidenceAndMarginThresholdsRemainInclusive() {
        val accepted = LeafClassifier.evaluateClassificationScores(
            top1Index = 13,
            top1ClassName = labels.getValue(13),
            top1Confidence = AIConfig.DISEASE_CONFIDENCE_THRESHOLD,
            top2ClassName = labels.getValue(14),
            top2Confidence = 0.3f,
            margin = AIConfig.DISEASE_MARGIN_THRESHOLD
        )
        assertTrue(accepted is ClassificationResult.Accepted)
    }

    @Test
    fun invalidOutputsNeverReachAcceptedOrTreatmentState() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f)) {
            val probabilities = FloatArray(22)
            probabilities[0] = 0.9f
            probabilities[21] = bad
            assertRejected(
                LeafClassifier.classifyProbabilities(probabilities, labels),
                RejectedReason.UnknownLeaf
            )
        }
        for (size in listOf(0, 1, 21, 23)) {
            assertRejected(
                LeafClassifier.classifyProbabilities(FloatArray(size), labels),
                RejectedReason.UnknownLeaf
            )
        }
    }

    @Test
    fun missingWinningLabelIsRejected() {
        val probabilities = FloatArray(22)
        probabilities[21] = 1f
        assertRejected(
            LeafClassifier.classifyProbabilities(probabilities, labels - 21),
            RejectedReason.UnknownLeaf
        )
    }

    @Test
    fun uncalibratedModelCannotIssueCareGuidesEvenWhenCertain() {
        val p = FloatArray(22); p[0] = 1f
        val result = LeafClassifier.classifyProbabilities(p, labels, acceptanceEnabled = false)
        assertFalse(result.isAccepted)
        assertTrue(result.isProvisional)
        assertEquals(1f, result.top1Confidence, 0f)
    }

    @Test
    fun invalidThresholdArraysCannotAcceptAConfidentHealthyResult() {
        val p = FloatArray(22).apply { this[21] = 1f }
        for (thresholds in listOf(FloatArray(21), FloatArray(23), FloatArray(22) { Float.NaN },
            FloatArray(22) { -1f }, FloatArray(22) { Float.POSITIVE_INFINITY })) {
            assertRejected(LeafClassifier.classifyProbabilities(p, labels, confidenceThresholds = thresholds),
                RejectedReason.UnknownLeaf)
            assertRejected(LeafClassifier.classifyProbabilities(p, labels, marginThresholds = thresholds),
                RejectedReason.UnknownLeaf)
        }
    }

    @Test
    fun invalidSoftmaxSumIsRejected() {
        val p = FloatArray(22) { 0.1f }
        assertRejected(LeafClassifier.classifyProbabilities(p, labels), RejectedReason.UnknownLeaf)
    }

    private fun assertRejected(result: LeafClassifier.Result, reason: RejectedReason) {
        assertTrue(result.classification is ClassificationResult.Rejected)
        assertEquals(reason, (result.classification as ClassificationResult.Rejected).reason)
        assertFalse(result.isAccepted)
        assertNull(result.prediction)
        val detection = DetectionResult.fromClassification(result.classification, result.message)
        assertFalse(detection.isSuccess)
        assertFalse(detection.isPlantIdentified)
        assertNull(detection.extractDiseasePrediction())
        assertEquals(result.message, (detection as DetectionResult.DiseaseRejected).message)
    }
}
