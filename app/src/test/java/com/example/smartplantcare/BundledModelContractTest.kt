package com.example.smartplantcare

import com.example.smartplantcare.ML.AIConfig
import com.example.smartplantcare.ML.LeafClassifier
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
    fun enabledPolicyCanAcceptStrongScoresWithoutChangingThem() {
        val confidence = contract.getAsJsonArray("confidence_thresholds").map { it.asFloat }.toFloatArray()
        val margin = contract.getAsJsonArray("margin_thresholds").map { it.asFloat }.toFloatArray()
        assertTrue("The current scanner must not blanket-reject every photo", contract["acceptance_enabled"].asBoolean)
        val candidate = (0 until 22).first { confidence[it] <= 1 && margin[it] <= 1 }
        val scores = FloatArray(22).apply { this[candidate] = 1f }
        val result = LeafClassifier.classifyProbabilities(scores, labels, confidence, margin, true)
        assertTrue(result.isAccepted)
        assertArrayEquals(scores, result.probabilities, 0f)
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
    fun sixtyPercentIsInclusiveAndLowerScoresRemainRejected() {
        val confidence = contract.getAsJsonArray("confidence_thresholds").map { it.asFloat }.toFloatArray()
        val margin = contract.getAsJsonArray("margin_thresholds").map { it.asFloat }.toFloatArray()
        assertTrue(confidence.all { it == 0.60f })
        assertEquals(0.60f, AIConfig.DISEASE_CONFIDENCE_THRESHOLD, 0f)
        val boundary = FloatArray(22).apply { this[0] = 0.6f; this[1] = 0.4f }
        assertTrue(LeafClassifier.classifyProbabilities(boundary, labels, confidence, margin, true).isAccepted)
        val below = FloatArray(22).apply { this[0] = 0.599f; this[1] = 0.401f }
        val rejected = LeafClassifier.classifyProbabilities(below, labels, confidence, margin, true)
        assertFalse(rejected.isAccepted)
        assertEquals(0.599f, rejected.top1Confidence, 0f)
    }
}
