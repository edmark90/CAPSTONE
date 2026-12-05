package com.example.smartplantcare.ML

/** Inference settings for the single, 22-class leaf disease model. */
object AIConfig {
    // Conservative fallback for pure score evaluation. Runtime uses the hash-bound contract.
    const val DISEASE_CONFIDENCE_THRESHOLD = 0.80f
    const val DISEASE_MARGIN_THRESHOLD = 0.15f
    const val TFLITE_NUM_THREADS = 4
}
