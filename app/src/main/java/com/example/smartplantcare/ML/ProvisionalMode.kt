package com.example.smartplantcare.ML

import android.content.Context

/**
 * App-side switch for showing an explicitly unvalidated model estimate while the
 * deployed bundle has no calibrated acceptance (its contract sentinels reject
 * every prediction).
 *
 * IMPORTANT: these thresholds are NOT calibrated. They are not read from, and must
 * not be confused with, the export's `rejection_calibration.json` /
 * `confidence_thresholds` / `margin_thresholds`, which carry no independent camera
 * evidence. They do not establish accuracy, disease confirmation, or reliable
 * rejection of unsupported images. They only gate whether a raw score is worth
 * presenting to the user as a provisional suggestion.
 *
 * They are configurable in Settings so they can be tightened or disabled without
 * touching the classifier, and validated predictions always take precedence.
 */
data class ProvisionalSettings(
    val enabled: Boolean,
    val confidenceThreshold: Float,
    val marginThreshold: Float
)

object ProvisionalMode {
    const val PREFS_NAME = "smartplantcare_settings"
    const val KEY_ENABLED = "provisional_disease_enabled"
    const val KEY_CONFIDENCE = "provisional_disease_confidence"
    const val KEY_MARGIN = "provisional_disease_margin"

    // Uncalibrated defaults, deliberately conservative. Never a validated cutoff.
    const val DEFAULT_ENABLED = true
    const val DEFAULT_CONFIDENCE = 0.60f
    const val DEFAULT_MARGIN = 0.15f

    // Bounds for the Settings controls.
    const val MIN_CONFIDENCE = 0.30f
    const val MAX_CONFIDENCE = 0.95f
    const val MIN_MARGIN = 0.00f
    const val MAX_MARGIN = 0.50f

    fun load(context: Context): ProvisionalSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ProvisionalSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED),
            confidenceThreshold = prefs.getFloat(KEY_CONFIDENCE, DEFAULT_CONFIDENCE)
                .coerceIn(MIN_CONFIDENCE, MAX_CONFIDENCE),
            marginThreshold = prefs.getFloat(KEY_MARGIN, DEFAULT_MARGIN)
                .coerceIn(MIN_MARGIN, MAX_MARGIN)
        )
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setConfidenceThreshold(context: Context, value: Float) {
        prefs(context).edit()
            .putFloat(KEY_CONFIDENCE, value.coerceIn(MIN_CONFIDENCE, MAX_CONFIDENCE))
            .apply()
    }

    fun setMarginThreshold(context: Context, value: Float) {
        prefs(context).edit()
            .putFloat(KEY_MARGIN, value.coerceIn(MIN_MARGIN, MAX_MARGIN))
            .apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
