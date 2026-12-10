package com.example.smartplantcare.ML

import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.PredictionResult.PredictionResult

/** Final result of the single disease model, after confidence and margin checks. */
sealed class DetectionResult {
    data class DiseaseRejected(val message: String) : DetectionResult()

    /** A validated diagnosis, accepted by the calibrated bundle thresholds. */
    data class DiseaseAccepted(val diseasePrediction: PredictionResult) : DetectionResult() {
        val plantType: PlantType
            get() = PlantType.fromDiseaseClassIndex(diseasePrediction.classIndex)

        val diseaseConfidence: Float
            get() = diseasePrediction.confidence
    }

    /**
     * An unvalidated model estimate shown while the bundle has no calibrated
     * acceptance. It exposes the predicted class, raw score and general care
     * information. A user may save the scan without changing its model scores.
     */
    data class ProvisionalPrediction(val diseasePrediction: PredictionResult) : DetectionResult() {
        val plantType: PlantType
            get() = PlantType.fromDiseaseClassIndex(diseasePrediction.classIndex)

        val diseaseConfidence: Float
            get() = diseasePrediction.confidence
    }

    /** True only for a validated diagnosis. */
    val isSuccess: Boolean
        get() = this is DiseaseAccepted

    /** True when this is an unvalidated estimate. */
    val isProvisional: Boolean
        get() = this is ProvisionalPrediction

    /** True whenever a predicted class can be shown. */
    val hasPrediction: Boolean
        get() = this is DiseaseAccepted || this is ProvisionalPrediction

    val plantTypeOrNull: PlantType?
        get() = when (this) {
            is DiseaseAccepted -> plantType
            is ProvisionalPrediction -> plantType
            is DiseaseRejected -> null
        }

    val diseaseConfidenceOrNull: Float?
        get() = when (this) {
            is DiseaseAccepted -> diseaseConfidence
            is ProvisionalPrediction -> diseaseConfidence
            is DiseaseRejected -> null
        }

    // A rejected disease score cannot independently confirm the plant anymore.
    val isPlantIdentified: Boolean
        get() = plantTypeOrNull.let { it != null && it != PlantType.UNKNOWN }

    fun extractDiseasePrediction(): PredictionResult? = when (this) {
        is DiseaseAccepted -> diseasePrediction
        is ProvisionalPrediction -> diseasePrediction
        is DiseaseRejected -> null
    }

    companion object {
        fun fromClassification(classification: ClassificationResult, message: String): DetectionResult =
            when (classification) {
                is ClassificationResult.Accepted -> DiseaseAccepted(classification.prediction)
                is ClassificationResult.Provisional -> ProvisionalPrediction(classification.prediction)
                is ClassificationResult.Rejected -> DiseaseRejected(message)
            }
    }
}
