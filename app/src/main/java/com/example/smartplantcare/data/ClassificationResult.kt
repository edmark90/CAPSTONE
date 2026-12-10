package com.example.smartplantcare.data

import com.example.smartplantcare.data.PredictionResult.PredictionResult

/**
 * Model-bound confidence and margin rejection.
 *
 * Outcome of post-inference confidence and margin checks in [com.example.smartplantcare.ML.LeafClassifier].
 */
sealed class ClassificationResult {

    abstract val top1Index: Int
    abstract val top1ClassName: String
    abstract val top1Confidence: Float
    abstract val top2ClassName: String
    abstract val top2Confidence: Float
    abstract val margin: Float

    data class Accepted(
        val prediction: PredictionResult,
        override val top1Index: Int,
        override val top1ClassName: String,
        override val top1Confidence: Float,
        override val top2ClassName: String,
        override val top2Confidence: Float,
        override val margin: Float
    ) : ClassificationResult()

    data class Rejected(
        val reason: RejectedReason,
        override val top1Index: Int,
        override val top1ClassName: String,
        override val top1Confidence: Float,
        override val top2ClassName: String,
        override val top2Confidence: Float,
        override val margin: Float
    ) : ClassificationResult()

    /**
     * Raw model estimate shown while the bundle has no calibrated acceptance.
     *
     * This is NOT a validated diagnosis. It exists so the user can see the model's
     * best guess, its score, and general care information. Users can save the scan
     * with its original score; saving does not validate it. The thresholds that produced it are
     * app-side provisional values, not the export's calibrated cutoffs.
     */
    data class Provisional(
        val prediction: PredictionResult,
        override val top1Index: Int,
        override val top1ClassName: String,
        override val top1Confidence: Float,
        override val top2ClassName: String,
        override val top2Confidence: Float,
        override val margin: Float,
        val confidenceThreshold: Float,
        val marginThreshold: Float
    ) : ClassificationResult()
}

enum class RejectedReason {
    LowConfidence,
    LowMargin,
    UncalibratedModel,
    UnknownLeaf
}

object ClassificationMessages {
    // Scores remain unchanged when a result is rejected.
    const val LOW_CONFIDENCE =
        "Unable to confidently identify the plant or disease. Please try again."
    const val LOW_MARGIN =
        "This leaf could not be confidently distinguished from similar classes."
    const val UNKNOWN_LEAF =
        "The image could not be confidently matched to a supported plant and condition. Try another clear leaf photo."
    const val UNCALIBRATED_MODEL =
        "A diagnosis cannot be confirmed. This scanner has not been validated on independent camera photos and unsupported images. A high model score does not confirm plant identity or health."
    const val PROVISIONAL_TITLE =
        "Provisional estimate — not a validated diagnosis"
    const val PROVISIONAL_DETAIL =
        "This is the model's best guess. The scanner has no independent camera validation, so treat it as a suggestion and confirm with a qualified local advisor before acting."
    const val PROVISIONAL_SCOPE =
        "Model estimate only. The confidence score is the raw model output, not a validated accuracy."

    fun messageFor(reason: RejectedReason): String = when (reason) {
        RejectedReason.LowConfidence -> LOW_CONFIDENCE
        RejectedReason.LowMargin -> LOW_MARGIN
        RejectedReason.UncalibratedModel -> UNCALIBRATED_MODEL
        RejectedReason.UnknownLeaf -> UNKNOWN_LEAF
    }
}
