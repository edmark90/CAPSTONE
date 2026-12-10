package com.example.smartplantcare.ML

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.example.smartplantcare.data.ClassificationMessages
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.PredictionResult.PredictionResult
import com.example.smartplantcare.data.RejectedReason
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Tensor
import java.nio.ByteBuffer
import java.util.Locale

/** Classifies all 22 disease/healthy classes using the model's original scores. */
class LeafClassifier(context: Context) {
    private val appContext = context.applicationContext
    private val interpreterLock = Any()
    private val labels = LabelLoader.loadLabels(appContext).also { mapping ->
        require(mapping.keys == (0 until ModelConfig.NUM_CLASSES).toSet() && mapping.values.none { it.isBlank() }) {
            "Disease labels do not match the model's ${ModelConfig.NUM_CLASSES} classes"
        }
        require(mapping.values.toSet() == DiseaseRepository.getAllSupportedKeys()) {
            "Model labels do not match existing care guides"
        }
    }
    private val contract = ModelContract(appContext, labels)
    private val interpreter = ModelLoader.createInterpreter(appContext)
    private val inputSpec: TensorSpec
    private val outputSpec: TensorSpec
    private var reusableInput: ByteBuffer? = null

    init {
        try {
            inputSpec = inspectTensor(interpreter.getInputTensor(0))
            outputSpec = inspectTensor(interpreter.getOutputTensor(0))
            require(inputSpec.shape.contentEquals(intArrayOf(1, ModelConfig.INPUT_HEIGHT, ModelConfig.INPUT_WIDTH, ModelConfig.CHANNELS))) {
                "Unexpected disease model input shape: ${inputSpec.shape.contentToString()}"
            }
            require(outputSpec.shape.contentEquals(intArrayOf(1, ModelConfig.NUM_CLASSES))) {
                "Unexpected disease model output shape: ${outputSpec.shape.contentToString()}"
            }
            // The exporter's declarations are authoritative: compare the live tensors
            // with them instead of assuming a dtype from the asset filename.
            require(contract.inputTensor.matches(inputSpec)) { "Input tensor and contract disagree" }
            require(contract.outputTensor.matches(outputSpec)) { "Output tensor and contract disagree" }
            for (spec in listOf(inputSpec, outputSpec)) {
                require(spec.dataType == DataType.FLOAT32 || (spec.scale > 0f && spec.scale.isFinite())) { "Invalid quantization scale" }
            }
            val supportedTypes = setOf(DataType.FLOAT32, DataType.UINT8, DataType.INT8)
            require(inputSpec.dataType in supportedTypes && outputSpec.dataType in supportedTypes) {
                "Unsupported disease model tensor type"
            }
        } catch (e: Exception) {
            interpreter.close()
            throw e
        }
    }

    data class TensorSpec(
        val dataType: DataType,
        val shape: IntArray,
        val scale: Float,
        val zeroPoint: Int
    )

    data class Result(
        val classification: ClassificationResult,
        val message: String,
        val probabilities: FloatArray,
        val top1Index: Int,
        val top1Confidence: Float,
        val top2Confidence: Float,
        val margin: Float
    ) {
        val prediction: PredictionResult?
            get() = when (val result = classification) {
                is ClassificationResult.Accepted -> result.prediction
                is ClassificationResult.Provisional -> result.prediction
                is ClassificationResult.Rejected -> null
            }

        val isAccepted: Boolean
            get() = classification is ClassificationResult.Accepted

        /** Raw estimate shown without asserting a validated diagnosis. */
        val isProvisional: Boolean
            get() = classification is ClassificationResult.Provisional

        /** True whenever the user can see a predicted class (validated or provisional). */
        val hasPrediction: Boolean
            get() = prediction != null

        val isUncertain: Boolean
            get() = classification is ClassificationResult.Rejected
    }

    /** Pass rotation 0 for images that already have EXIF orientation applied. */
    fun classify(bitmap: Bitmap, rotationDegrees: Int = 0): Result = synchronized(interpreterLock) {
        var readable: Bitmap? = null
        try {
            require(!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) { "Invalid image" }
            // Gallery/image libraries can supply HARDWARE bitmaps. getPixel() in
            // the quality check must use a software copy, just like preprocessing.
            val pixels = ImageProcessor.ensureArgb8888(bitmap, recycleSource = false)
            if (pixels !== bitmap) readable = pixels
            ImageProcessor.qualityIssue(pixels)?.let { return invalidResult(it) }
            val input = ImageProcessor.buildModelInput(pixels, rotationDegrees, inputSpec, reusableInput)
            reusableInput = input
            val provisional = ProvisionalMode.load(appContext)
            classifyProbabilities(runInference(input), labels, contract.confidenceThresholds,
                contract.marginThresholds, contract.acceptanceEnabled,
                contract.probabilitySumTolerance,
                provisional.enabled, provisional.confidenceThreshold, provisional.marginThreshold).also { result ->
                if (com.example.smartplantcare.BuildConfig.DEBUG) {
                    Log.i(TAG, "model=${contract.modelId} top1=${result.top1Index} score=${result.top1Confidence} " +
                        "margin=${result.margin} requiredConfidence=${contract.confidenceThresholds.getOrNull(result.top1Index)} " +
                        "requiredMargin=${contract.marginThresholds.getOrNull(result.top1Index)} " +
                        "calibration=${contract.calibrationStatus} accepted=${result.isAccepted} " +
                        "provisional=${result.isProvisional} " +
                        "reason=${(result.classification as? ClassificationResult.Rejected)?.reason}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Disease classification failed", e)
            invalidResult("Failed to analyze image. Please try again.")
        } finally {
            readable?.recycle()
        }
    }

    fun classifyFromUri(uri: Uri): Result {
        val bitmap = ImageProcessor.loadBitmapFromUri(appContext, uri)
        return try {
            classify(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun runInference(input: ByteBuffer): FloatArray = synchronized(interpreterLock) {
        when (outputSpec.dataType) {
            DataType.FLOAT32 -> {
                val output = Array(1) { FloatArray(ModelConfig.NUM_CLASSES) }
                interpreter.run(input, output)
                output[0]
            }
            DataType.UINT8, DataType.INT8 -> {
                val output = Array(1) { ByteArray(ModelConfig.NUM_CLASSES) }
                interpreter.run(input, output)
                FloatArray(ModelConfig.NUM_CLASSES) { index ->
                    val quantized = if (outputSpec.dataType == DataType.UINT8) {
                        output[0][index].toInt() and 0xFF
                    } else {
                        output[0][index].toInt()
                    }
                    (quantized - outputSpec.zeroPoint) * outputSpec.scale
                }
            }
            else -> error("Unsupported output type: ${outputSpec.dataType}")
        }
    }

    private fun inspectTensor(tensor: Tensor): TensorSpec = TensorSpec(
        dataType = tensor.dataType(),
        shape = tensor.shape(),
        scale = tensor.quantizationParams().scale,
        zeroPoint = tensor.quantizationParams().zeroPoint
    )

    fun cleanup() {
        synchronized(interpreterLock) { interpreter.close() }
    }

    companion object {
        private const val TAG = "LeafClassifier"

        /** Shared by inference and regression tests. Never filters or renormalizes scores. */
        internal fun classifyProbabilities(
            probabilities: FloatArray, labels: Map<Int, String>,
            confidenceThresholds: FloatArray? = null, marginThresholds: FloatArray? = null,
            acceptanceEnabled: Boolean = true, probabilitySumTolerance: Float = 0.03f,
            provisionalEnabled: Boolean = false,
            provisionalConfidenceThreshold: Float = ProvisionalMode.DEFAULT_CONFIDENCE,
            provisionalMarginThreshold: Float = ProvisionalMode.DEFAULT_MARGIN
        ): Result {
            if (probabilities.size != ModelConfig.NUM_CLASSES ||
                probabilities.any { !it.isFinite() || it !in 0f..1f } ||
                probabilitySumTolerance !in 0f..1f ||
                kotlin.math.abs(probabilities.sum() - 1f) > probabilitySumTolerance ||
                listOfNotNull(confidenceThresholds, marginThresholds).any { thresholds ->
                    thresholds.size != ModelConfig.NUM_CLASSES ||
                        thresholds.any { !it.isFinite() || it !in 0f..1.1f }
                }
            ) {
                return invalidResult(ClassificationMessages.UNKNOWN_LEAF)
            }

            var top1Index = 0
            var top2Index = 1
            if (probabilities[top2Index] > probabilities[top1Index]) {
                top1Index = 1
                top2Index = 0
            }
            for (index in 2 until probabilities.size) {
                if (probabilities[index] > probabilities[top1Index]) {
                    top2Index = top1Index
                    top1Index = index
                } else if (probabilities[index] > probabilities[top2Index]) {
                    top2Index = index
                }
            }

            val top1Confidence = probabilities[top1Index]
            val top2Confidence = probabilities[top2Index]
            val margin = top1Confidence - top2Confidence
            val calibratedConfidence = confidenceThresholds?.get(top1Index) ?: AIConfig.DISEASE_CONFIDENCE_THRESHOLD
            val calibratedMargin = marginThresholds?.get(top1Index) ?: AIConfig.DISEASE_MARGIN_THRESHOLD
            // Provisional scoring only applies while the bundle has no calibrated acceptance.
            // A validated bundle is never downgraded to a provisional estimate.
            val provisionalActive = provisionalEnabled && !acceptanceEnabled &&
                provisionalConfidenceThreshold.isFinite() && provisionalConfidenceThreshold in 0f..1f &&
                provisionalMarginThreshold.isFinite() && provisionalMarginThreshold in 0f..1f
            val confidenceThreshold = if (provisionalActive) provisionalConfidenceThreshold else calibratedConfidence
            val marginThreshold = if (provisionalActive) provisionalMarginThreshold else calibratedMargin
            val classification = evaluateClassificationScores(
                top1Index = top1Index,
                top1ClassName = labels[top1Index],
                top1Confidence = top1Confidence,
                top2ClassName = labels[top2Index] ?: "unknown",
                top2Confidence = top2Confidence,
                margin = margin,
                confidenceThreshold = confidenceThreshold,
                marginThreshold = marginThreshold,
                acceptanceEnabled = acceptanceEnabled,
                provisionalEnabled = provisionalActive
            )
            val message = when (classification) {
                is ClassificationResult.Accepted ->
                    "Prediction: ${classification.top1ClassName} (${String.format(Locale.US, "%.1f", top1Confidence * 100)}%)"
                is ClassificationResult.Provisional -> String.format(Locale.US,
                    "Provisional estimate: %s (%.1f%% model score). Not a validated diagnosis.",
                    classification.top1ClassName, top1Confidence * 100)
                is ClassificationResult.Rejected -> when (classification.reason) {
                    RejectedReason.LowConfidence -> if (provisionalActive) String.format(Locale.US,
                        "Model score: %.1f%%. The provisional (uncalibrated) cutoff is %.0f%%. This estimate is not a validated diagnosis. Retake a clear photo of one leaf.",
                        top1Confidence * 100, confidenceThreshold * 100) else String.format(Locale.US,
                        "Model score: %.1f%%. At least %.0f%% is required to confirm this result. Retake a clear photo of one leaf.",
                        top1Confidence * 100, confidenceThreshold * 100)
                    RejectedReason.LowMargin -> if (provisionalActive) String.format(Locale.US,
                        "The closest provisional estimates are too similar (difference %.1f percentage points; provisional cutoff %.0f). This is not a validated diagnosis. Retake a photo showing the symptoms clearly.",
                        margin * 100, marginThreshold * 100) else String.format(Locale.US,
                        "The closest results are too similar (difference %.1f percentage points; required %.0f). Retake a photo showing the symptoms clearly.",
                        margin * 100, marginThreshold * 100)
                    RejectedReason.UncalibratedModel -> ClassificationMessages.UNCALIBRATED_MODEL
                    RejectedReason.UnknownLeaf -> ClassificationMessages.UNKNOWN_LEAF
                }
            }
            return Result(classification, message, probabilities, top1Index, top1Confidence, top2Confidence, margin)
        }

        internal fun evaluateClassificationScores(
            top1Index: Int,
            top1ClassName: String?,
            top1Confidence: Float,
            top2ClassName: String,
            top2Confidence: Float,
            margin: Float,
            confidenceThreshold: Float = AIConfig.DISEASE_CONFIDENCE_THRESHOLD,
            marginThreshold: Float = AIConfig.DISEASE_MARGIN_THRESHOLD,
            acceptanceEnabled: Boolean = true,
            provisionalEnabled: Boolean = false
        ): ClassificationResult {
            val reason = when {
                top1ClassName.isNullOrBlank() ||
                    top1Index !in 0 until ModelConfig.NUM_CLASSES ||
                    !top1Confidence.isFinite() || top1Confidence !in 0f..1f ||
                    !top2Confidence.isFinite() || top2Confidence !in 0f..1f ||
                    !margin.isFinite() || margin !in 0f..1f -> RejectedReason.UnknownLeaf
                !acceptanceEnabled && !provisionalEnabled -> RejectedReason.UncalibratedModel
                !confidenceThreshold.isFinite() || confidenceThreshold !in 0f..1.1f ||
                    !marginThreshold.isFinite() || marginThreshold !in 0f..1.1f -> RejectedReason.UnknownLeaf
                top1Confidence < confidenceThreshold -> RejectedReason.LowConfidence
                margin < marginThreshold -> RejectedReason.LowMargin
                else -> null
            }
            if (reason != null) {
                return ClassificationResult.Rejected(
                    reason = reason,
                    top1Index = top1Index,
                    top1ClassName = top1ClassName ?: "unknown",
                    top1Confidence = top1Confidence.takeIf { it.isFinite() } ?: 0f,
                    top2ClassName = top2ClassName,
                    top2Confidence = top2Confidence.takeIf { it.isFinite() } ?: 0f,
                    margin = margin.takeIf { it.isFinite() } ?: 0f
                )
            }
            val prediction = PredictionResult(top1Index, top1ClassName!!, top1Confidence)
            if (!acceptanceEnabled) {
                return ClassificationResult.Provisional(
                    prediction = prediction,
                    top1Index = top1Index,
                    top1ClassName = top1ClassName,
                    top1Confidence = top1Confidence,
                    top2ClassName = top2ClassName,
                    top2Confidence = top2Confidence,
                    margin = margin,
                    confidenceThreshold = confidenceThreshold,
                    marginThreshold = marginThreshold
                )
            }
            return ClassificationResult.Accepted(
                prediction = prediction,
                top1Index = top1Index,
                top1ClassName = top1ClassName,
                top1Confidence = top1Confidence,
                top2ClassName = top2ClassName,
                top2Confidence = top2Confidence,
                margin = margin
            )
        }

        private fun invalidResult(message: String): Result {
            val classification = ClassificationResult.Rejected(
                reason = RejectedReason.UnknownLeaf,
                top1Index = -1,
                top1ClassName = "unknown",
                top1Confidence = 0f,
                top2ClassName = "unknown",
                top2Confidence = 0f,
                margin = 0f
            )
            return Result(classification, message, FloatArray(ModelConfig.NUM_CLASSES), -1, 0f, 0f, 0f)
        }

        const val UNCERTAIN_MESSAGE = ClassificationMessages.UNKNOWN_LEAF
    }
}
