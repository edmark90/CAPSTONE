package com.example.smartplantcare

import android.content.Context
import com.example.smartplantcare.ML.ProvisionalMode

/** Keep inference tests independent of each other and the device's saved settings. */
internal class ScopedProvisionalSettings(
    context: Context,
    enabled: Boolean,
    confidence: Float = ProvisionalMode.DEFAULT_CONFIDENCE,
    margin: Float = ProvisionalMode.DEFAULT_MARGIN
) : AutoCloseable {
    private val prefs = context.getSharedPreferences(ProvisionalMode.PREFS_NAME, Context.MODE_PRIVATE)
    private val keys = listOf(ProvisionalMode.KEY_ENABLED, ProvisionalMode.KEY_CONFIDENCE, ProvisionalMode.KEY_MARGIN)
    private val previous = prefs.all.filterKeys { it in keys }

    init {
        check(prefs.edit().putBoolean(ProvisionalMode.KEY_ENABLED, enabled)
            .putFloat(ProvisionalMode.KEY_CONFIDENCE, confidence)
            .putFloat(ProvisionalMode.KEY_MARGIN, margin).commit())
    }

    override fun close() {
        val edit = prefs.edit()
        keys.forEach { edit.remove(it) }
        previous.forEach { (key, value) ->
            when (value) {
                is Boolean -> edit.putBoolean(key, value)
                is Float -> edit.putFloat(key, value)
            }
        }
        check(edit.commit())
    }
}
