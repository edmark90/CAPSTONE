package com.example.smartplantcare.ML

/** Crop encoded by a disease class in class_mapping.json. */
enum class PlantType {
    TOMATO,
    EGGPLANT,
    CHILI,
    UNKNOWN;

    companion object {
        /** Uses disease class indices, including the three healthy classes. */
        fun fromDiseaseClassIndex(index: Int): PlantType = when (index) {
            in 0..5 -> CHILI
            in 6..11 -> EGGPLANT
            in 12..21 -> TOMATO
            else -> UNKNOWN
        }
    }

    fun getDisplayName(): String = when (this) {
        TOMATO -> "Tomato"
        EGGPLANT -> "Eggplant"
        CHILI -> "Chili"
        UNKNOWN -> "Unknown"
    }
}
