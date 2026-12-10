package com.example.smartplantcare.ML

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Model weights, labels, tensor declarations, preprocessing and rejection rules
 * are one versioned deployment unit exported by the training notebook.
 *
 * Nothing about the graph is inferred from the historical `model_int8.tflite`
 * filename: the input/output types, quantization and external pixel scale all
 * come from this contract and are cross-checked against the loaded interpreter.
 */
class ModelContract(context: Context, labels: Map<Int, String>) {

    /** Tensor declaration written by the exporter. */
    data class DeclaredTensor(
        val shape: IntArray,
        val dtype: String,
        val scale: Float,
        val zeroPoint: Int
    ) {
        /** True when the live interpreter tensor matches the exported declaration. */
        fun matches(actual: LeafClassifier.TensorSpec): Boolean =
            actual.dataType.name.lowercase(Locale.US) == dtype &&
                actual.shape.contentEquals(shape) &&
                kotlin.math.abs(actual.scale - scale) < 1e-6f &&
                actual.zeroPoint == zeroPoint
    }

    private val json = JSONObject(
        context.assets.open("model_contract.json").bufferedReader().use { it.readText() }
    )

    val calibrationStatus: String = json.getString("calibration_status")
    // Honor the bundle's explicit enable/disable setting. Calibration status is
    // diagnostic metadata, not a second switch that silently rejects every scan.
    val acceptanceEnabled: Boolean = json.getBoolean("acceptance_enabled")
    val confidenceThresholds = FloatArray(ModelConfig.NUM_CLASSES) {
        json.getJSONArray("confidence_thresholds").getDouble(it).toFloat()
    }
    val marginThresholds = FloatArray(ModelConfig.NUM_CLASSES) {
        json.getJSONArray("margin_thresholds").getDouble(it).toFloat()
    }
    val inputDtype: String = json.getString("input_dtype")
    val outputDtype: String = json.getString("output_dtype")
    /** Softmax sum tolerance the exporter validates against. */
    val probabilitySumTolerance: Float = json.getDouble("probability_sum_tolerance").toFloat()
    val architecture: String = json.getString("architecture")
    /** How the exported graph scales the external [0,1] input internally. */
    val internalNormalization: String = json.getString("internal_normalization")
    val resize: String = json.getString("resize")
    val colorFormat: String = json.getString("color_format")
    val selectedFormat: String = json.getString("selected_format")
    val modelId: String = json.getString("model_sha256").take(12)

    val inputTensor: DeclaredTensor
    val outputTensor: DeclaredTensor

    init {
        require(json.getInt("schema_version") == 1) { "Unsupported model contract schema" }
        require(json.optInt("decode_max_edge", ImageProcessor.MAX_DECODE_EDGE) == ImageProcessor.MAX_DECODE_EDGE)

        // These are the transformations ImageProcessor actually performs. A bundle
        // that expects anything else must not be loaded, because scores would drift.
        require(json.getJSONArray("input_shape").let { a ->
            a.length() == 4 && (0..3).map { a.getInt(it) } ==
                listOf(1, ModelConfig.INPUT_HEIGHT, ModelConfig.INPUT_WIDTH, ModelConfig.CHANNELS)
        }) { "Model contract input shape disagrees with the implemented preprocessing" }
        require(json.getJSONArray("external_float_range").let { r ->
            r.length() == 2 && r.getDouble(0) == 0.0 && r.getDouble(1) == 1.0
        }) { "ImageProcessor supplies RGB in [0,1]; the contract must declare the same range" }
        require(resize == "bilinear_half_pixel_float") { "Unsupported resize declaration: $resize" }
        require(colorFormat == "RGB") { "Unsupported channel order: $colorFormat" }
        require(architecture.isNotBlank() && internalNormalization.isNotBlank()) {
            "Model contract must declare its architecture and internal normalization"
        }

        val specs = json.getJSONObject("tensor_specs")
        inputTensor = parseTensor(specs.getJSONObject("input"))
        outputTensor = parseTensor(specs.getJSONObject("output"))
        require(inputTensor.shape.contentEquals(intArrayOf(
            1, ModelConfig.INPUT_HEIGHT, ModelConfig.INPUT_WIDTH, ModelConfig.CHANNELS
        ))) { "Contract input tensor shape is not the implemented image geometry" }
        require(outputTensor.shape.contentEquals(intArrayOf(1, ModelConfig.NUM_CLASSES))) {
            "Contract output tensor shape does not cover ${ModelConfig.NUM_CLASSES} classes"
        }
        require(inputDtype == inputTensor.dtype && outputDtype == outputTensor.dtype) {
            "Contract dtype fields disagree with its tensor declarations"
        }
        for (tensor in listOf(inputTensor, outputTensor)) {
            require(tensor.dtype in setOf("float32", "uint8", "int8")) {
                "Unsupported tensor dtype: ${tensor.dtype}"
            }
            require(tensor.dtype == "float32" || (tensor.scale > 0f && tensor.scale.isFinite())) {
                "Quantized tensor needs a positive finite scale"
            }
        }

        val names = json.getJSONArray("labels")
        require(names.length() == labels.size && labels.all { (i, name) -> names.getString(i) == name }) {
            "Model contract and care-guide label order disagree"
        }
        require(confidenceThresholds.all { it.isFinite() && it in 0f..1.1f })
        require(marginThresholds.all { it.isFinite() && it in 0f..1.1f })
        require(json.getJSONArray("confidence_thresholds").length() == ModelConfig.NUM_CLASSES)
        require(json.getJSONArray("margin_thresholds").length() == ModelConfig.NUM_CLASSES)
        require(probabilitySumTolerance.isFinite() && probabilitySumTolerance in 0f..1f) {
            "Invalid probability_sum_tolerance"
        }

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
            throw ModelAssetsMismatchException(
                "Model and contract hash disagree: expected ${json.getString("model_sha256")}, found $actual"
            )
        }
    }

    private fun parseTensor(tensor: JSONObject): DeclaredTensor {
        val shape = tensor.getJSONArray("shape").let { a -> IntArray(a.length()) { a.getInt(it) } }
        return DeclaredTensor(
            shape = shape,
            dtype = tensor.getString("dtype").lowercase(Locale.US),
            scale = tensor.getDouble("scale").toFloat(),
            zeroPoint = tensor.getInt("zero_point")
        )
    }
}

internal class ModelAssetsMismatchException(message: String) : IllegalStateException(message)
