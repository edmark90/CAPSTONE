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

    fun messageFor(reason: RejectedReason): String = when (reason) {
        RejectedReason.LowConfidence -> LOW_CONFIDENCE
        RejectedReason.LowMargin -> LOW_MARGIN
        RejectedReason.UncalibratedModel -> UNCALIBRATED_MODEL
        RejectedReason.UnknownLeaf -> UNKNOWN_LEAF
    }
}
