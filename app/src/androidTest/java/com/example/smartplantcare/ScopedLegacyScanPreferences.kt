package com.example.smartplantcare

import android.content.Context

/** Exercise an upgrade with old scan settings, then restore the original preferences. */
internal class ScopedLegacyScanPreferences(
    context: Context,
    enabled: Boolean,
    confidence: Float,
    margin: Float
) : AutoCloseable {
    private val prefs = context.getSharedPreferences("smartplantcare_settings", Context.MODE_PRIVATE)
    private val enabledKey = "provisional_disease_enabled"
    private val confidenceKey = "provisional_disease_confidence"
    private val marginKey = "provisional_disease_margin"
    private val keys = listOf(enabledKey, confidenceKey, marginKey)
    private val previous = prefs.all.filterKeys { it in keys }

    init {
        check(prefs.edit().putBoolean(enabledKey, enabled)
            .putFloat(confidenceKey, confidence)
            .putFloat(marginKey, margin).commit())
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
