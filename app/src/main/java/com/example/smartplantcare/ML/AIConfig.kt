package com.example.smartplantcare.ML

/** Inference settings for the single, 22-class leaf disease model. */
object AIConfig {
    // Fixed application score floors. These values do not establish diagnostic accuracy.
    const val DISEASE_CONFIDENCE_THRESHOLD = 0.50f
    const val DISEASE_MARGIN_THRESHOLD = 0.15f
    const val TFLITE_NUM_THREADS = 4
}
