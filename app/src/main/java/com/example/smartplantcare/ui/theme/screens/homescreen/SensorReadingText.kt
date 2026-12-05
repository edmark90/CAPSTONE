package com.example.smartplantcare.ui.theme.screens.homescreen

import java.util.Locale

/** Never format missing or corrupt telemetry as a number or a long raw sensor token. */
internal fun sensorPercentageText(value: Float?, available: Boolean): String =
    if (available && value != null && value.isFinite() && value in 0f..100f)
        String.format(Locale.US, "%.0f%%", value) else "--"
