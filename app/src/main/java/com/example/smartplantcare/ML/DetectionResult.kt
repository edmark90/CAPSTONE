package com.example.smartplantcare.ML

import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.PredictionResult.PredictionResult

/** Final result of the single disease model, after confidence and margin checks. */
sealed class DetectionResult {
    data class DiseaseRejected(val message: String) : DetectionResult()

    data class DiseaseAccepted(val diseasePrediction: PredictionResult) : DetectionResult() {
        val plantType: PlantType
            get() = PlantType.fromDiseaseClassIndex(diseasePrediction.classIndex)

        val diseaseConfidence: Float
            get() = diseasePrediction.confidence
    }

    val isSuccess: Boolean
        get() = this is DiseaseAccepted

    // A rejected disease score cannot independently confirm the plant anymore.
    val isPlantIdentified: Boolean
        get() = this is DiseaseAccepted && plantType != PlantType.UNKNOWN

    fun extractDiseasePrediction(): PredictionResult? =
        (this as? DiseaseAccepted)?.diseasePrediction

    companion object {
        fun fromClassification(classification: ClassificationResult, message: String): DetectionResult =
            when (classification) {
                is ClassificationResult.Accepted -> DiseaseAccepted(classification.prediction)
                is ClassificationResult.Rejected -> DiseaseRejected(message)
            }
    }
}
