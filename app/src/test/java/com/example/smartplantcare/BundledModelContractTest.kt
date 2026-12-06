package com.example.smartplantcare

import com.example.smartplantcare.ML.AIConfig
import com.example.smartplantcare.ML.LeafClassifier
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.RejectedReason
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class BundledModelContractTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    private val contract = JsonParser.parseString(File(assets, "model_contract.json").readText()).asJsonObject
    private val labels = JsonParser.parseString(File(assets, "class_mapping.json").readText()).asJsonObject
        .entrySet().associate { it.key.toInt() to it.value.asString }

    @Test
    fun packagedWeightsAndContractBelongToTheSameExport() {
        val digest = MessageDigest.getInstance("SHA-256")
        File(assets, "model_int8.tflite").inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("Updating weights also requires the matching contract", contract["model_sha256"].asString, actual)
        assertEquals((0 until 22).map { labels.getValue(it) }, contract.getAsJsonArray("labels").map { it.asString })
    }

    @Test
    fun enabledBundleAcceptsStrongScoresForAll22ClassesWithoutChangingThem() {
        val confidence = contract.getAsJsonArray("confidence_thresholds").map { it.asFloat }.toFloatArray()
        val margin = contract.getAsJsonArray("margin_thresholds").map { it.asFloat }.toFloatArray()
        val allowed = contract["acceptance_enabled"].asBoolean
        assertTrue("The current bundle explicitly enables score-based predictions", allowed)
        for (candidate in 0 until 22) {
            val scores = FloatArray(22).apply { this[candidate] = 1f }
            val result = LeafClassifier.classifyProbabilities(scores, labels, confidence, margin, allowed)
            assertTrue(result.isAccepted)
            assertEquals(labels[candidate], result.prediction!!.className)
            assertEquals(candidate, result.top1Index)
            assertArrayEquals(scores, result.probabilities, 0f)
        }
    }

    @Test
    fun uncertainResultExplainsTheActualScoreAndCutoff() {
        val scores = FloatArray(22).apply { this[0] = 0.55f; this[1] = 0.3f; this[2] = 0.15f }
        val result = LeafClassifier.classifyProbabilities(scores, labels)
        assertFalse(result.isAccepted)
        assertTrue(result.message.contains("55.0%"))
        assertTrue(result.message.contains("${(AIConfig.DISEASE_CONFIDENCE_THRESHOLD * 100).toInt()}%"))
        assertFalse(result.message.contains("not a recognized leaf"))
    }

    @Test
    fun enabledBundleStillRejectsWeakScoresAndHonorsExplicitDisable() {
        val confidence = contract.getAsJsonArray("confidence_thresholds").map { it.asFloat }.toFloatArray()
        val margin = contract.getAsJsonArray("margin_thresholds").map { it.asFloat }.toFloatArray()
        val scores = FloatArray(22).apply { this[21] = 0.55f; this[0] = 0.45f }
        val weak = LeafClassifier.classifyProbabilities(scores, labels, confidence, margin,
            contract["acceptance_enabled"].asBoolean)
        assertFalse(weak.isAccepted)
        assertEquals(RejectedReason.LowConfidence, (weak.classification as ClassificationResult.Rejected).reason)
        val strong = FloatArray(22).apply { this[21] = 1f }
        val disabled = LeafClassifier.classifyProbabilities(strong, labels, confidence, margin, false)
        assertFalse(disabled.isAccepted)
        assertNull(disabled.prediction)
    }
}
