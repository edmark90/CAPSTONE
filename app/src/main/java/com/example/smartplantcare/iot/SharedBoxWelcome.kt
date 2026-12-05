package com.example.smartplantcare.iot

import java.util.Locale

/** Presentation data scoped to a device the signed-in member has just joined. */
data class SharedBoxWelcome(
    val deviceId: String,
    val boxName: String = "SmartPlantCare Box",
    val ownerUid: String = "",
    val ownerName: String = "",
    val ownerEmail: String = "",
    val ownerPhotoUrl: String = "",
    val role: DeviceRole = DeviceRole.VIEWER
) {
    val displayOwnerName: String
        get() = ownerName.trim().ifBlank { ownerEmail.trim().substringBefore('@') }.ifBlank { "Device Owner" }

    val ownerInitial: String
        get() = displayOwnerName.firstOrNull { it.isLetterOrDigit() }?.toString()?.uppercase(Locale.ROOT) ?: "O"

    val photoUrl: String?
        get() = ownerPhotoUrl.trim().takeIf { it.startsWith("https://", ignoreCase = true) }
}
