package com.example.smartplantcare.ML

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

/** Model, labels and rejection calibration are one versioned deployment unit. */
class ModelContract(context: Context, labels: Map<Int, String>) {
    private val json = JSONObject(context.assets.open("model_contract.json").bufferedReader().use { it.readText() })
    val calibrationStatus = json.getString("calibration_status")
    // Honor the bundle's explicit enable/disable setting. Calibration status is
    // diagnostic metadata, not a second switch that silently rejects every scan.
    // Provisional scores do not establish disease accuracy or unknown-plant rejection.
    val acceptanceEnabled = json.getBoolean("acceptance_enabled")
    val confidenceThresholds = FloatArray(ModelConfig.NUM_CLASSES) { json.getJSONArray("confidence_thresholds").getDouble(it).toFloat() }
    val marginThresholds = FloatArray(ModelConfig.NUM_CLASSES) { json.getJSONArray("margin_thresholds").getDouble(it).toFloat() }
    val inputDtype: String = json.getString("input_dtype")
    val outputDtype: String = json.getString("output_dtype")
    val modelId: String = json.getString("model_sha256").take(12)

    init {
        require(json.getInt("schema_version") == 1)
        require(json.optInt("decode_max_edge", 1600) == ImageProcessor.MAX_DECODE_EDGE)
        require(json.getString("resize") == "bilinear_half_pixel_float")
        require(json.getString("color_format") == "RGB")
        require(json.getString("internal_normalization") == "2*x-1")
        require(json.getJSONArray("external_float_range").let { it.getDouble(0) == 0.0 && it.getDouble(1) == 1.0 })
        require(json.getJSONArray("input_shape").let { a ->
            a.length() == 4 && (0..3).map { a.getInt(it) } == listOf(1, 224, 224, 3)
        })
        val names = json.getJSONArray("labels")
        require(names.length() == labels.size && labels.all { (i, name) -> names.getString(i) == name }) {
            "Model contract and care-guide label order disagree"
        }
        require(confidenceThresholds.all { it.isFinite() && it in 0f..1.1f })
        require(marginThresholds.all { it.isFinite() && it in 0f..1.1f })
        require(json.getJSONArray("confidence_thresholds").length() == ModelConfig.NUM_CLASSES)
        require(json.getJSONArray("margin_thresholds").length() == ModelConfig.NUM_CLASSES)
        val digest = MessageDigest.getInstance("SHA-256")
        context.assets.open(ModelConfig.MODEL_FILENAME).use { stream ->
            val chunk = ByteArray(65536)
            while (true) {
                val n = stream.read(chunk)
                if (n < 0) break
                digest.update(chunk, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        if (actual != json.getString("model_sha256")) {
            throw ModelAssetsMismatchException("Model and contract hash disagree: expected ${json.getString("model_sha256")}, found $actual")
        }
    }

}

internal class ModelAssetsMismatchException(message: String) : IllegalStateException(message)
