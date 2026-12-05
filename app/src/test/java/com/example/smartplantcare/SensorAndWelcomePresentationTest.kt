package com.example.smartplantcare

import com.example.smartplantcare.iot.SharedBoxWelcome
import com.example.smartplantcare.ui.theme.screens.homescreen.sensorPercentageText
import org.junit.Assert.*
import org.junit.Test

class SensorAndWelcomePresentationTest {
    @Test
    fun missingOfflineOrCorruptSensorValuesUseOneStablePlaceholder() {
        for (value in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f, 101f))
            assertEquals("--", sensorPercentageText(value, true))
        assertEquals("--", sensorPercentageText(80f, false))
        assertEquals("0%", sensorPercentageText(0f, true))
        assertEquals("100%", sensorPercentageText(100f, true))
        assertEquals("74%", sensorPercentageText(73.6f, true))
    }

    @Test
    fun welcomeUsesTheOwnerNameAndAuthenticatedPhotoWhenAvailable() {
        val owner = SharedBoxWelcome("box", ownerName = "  Elena Reyes  ", ownerEmail = "elena@example.com",
            ownerPhotoUrl = "https://example.com/photo.jpg")
        assertEquals("Elena Reyes", owner.displayOwnerName)
        assertEquals("E", owner.ownerInitial)
        assertEquals("https://example.com/photo.jpg", owner.photoUrl)
    }

    @Test
    fun noPhotoOrInvalidPhotoStillHasAnOwnerInitial() {
        val owner = SharedBoxWelcome("box", ownerEmail = "maria@example.com")
        assertEquals("maria", owner.displayOwnerName)
        assertEquals("M", owner.ownerInitial)
        assertNull(owner.photoUrl)
        assertNull(owner.copy(ownerPhotoUrl = "file:///private/photo.jpg").photoUrl)
        assertEquals("É", owner.copy(ownerName = "Élise").ownerInitial)
        assertEquals("Device Owner", SharedBoxWelcome("box").displayOwnerName)
    }
}
