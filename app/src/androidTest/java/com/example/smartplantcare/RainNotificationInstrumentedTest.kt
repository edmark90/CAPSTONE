package com.example.smartplantcare

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.data.NotificationHistoryRepository
import com.example.smartplantcare.iot.*
import com.example.smartplantcare.notification.AlertPreferences
import com.example.smartplantcare.notification.NotificationHelper
import com.example.smartplantcare.notification.ReservoirReminderCoordinator
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Local emulator test: synthetic hardware events; no real Firebase/FCM delivery. */
@RunWith(AndroidJUnit4::class)
class RainNotificationInstrumentedTest {
    @Test
    fun foregroundSplashAndSuspensionNotifyOnceWithoutConsumingFcmLedgerEarly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        FirebaseDatabase.getInstance("https://smartplantcare-7c3e5-default-rtdb.asia-southeast1.firebasedatabase.app").goOffline()
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        assertTrue(NotificationHelper.hasNotificationPermission(context))
        val settings = context.getSharedPreferences("smartplantcare_settings", Context.MODE_PRIVATE)
        val originalPreference = settings.getBoolean(AlertPreferences.KEY_IRRIGATION_RAIN, true)
        settings.edit().putBoolean(AlertPreferences.KEY_IRRIGATION_RAIN, true).commit()
        val device = "rain-test-${UUID.randomUUID()}"
        val now = IotDomainLogic.estimatedServerNowMs()
        val events = listOf(
            DeviceEvent("splash", "RAIN_SENSOR_WET", "info", "Unexpected Water on Rain Sensor",
                "Water detected; forecast below threshold. Check for splashing.", createdAt = now - 2000),
            DeviceEvent("suspended", "RAIN_SUSPENSION_STARTED", "critical", "Rain Confirmed - Irrigation Paused",
                "Rain confirmed. Irrigation has been temporarily suspended.", createdAt = now - 1000)
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        val ids = events.map { IotDomainLogic.stableNotificationId(device, it.type, it.crop) }
        val history = NotificationHistoryRepository(context)
        val store = ViewModelStore()
        lateinit var model: MyPlantsViewModel
        try {
            instrumentation.runOnMainSync {
                model = MyPlantsViewModel(context)
                store.put("rain-notifications", model)
            }
            val dispatch = MyPlantsViewModel::class.java.getDeclaredMethod(
                "dispatchNewDeviceEventNotifications", LiveDeviceSnapshot::class.java
            ).apply { isAccessible = true }
            val snapshot = LiveDeviceSnapshot(device, meta = DeviceMeta(displayName = "Rain test"), events = events)
            instrumentation.runOnMainSync { dispatch.invoke(model, snapshot) }
            val posted = manager.activeNotifications.filter { it.id in ids }
            assertEquals("Both fresh rain transitions must reach the Android notification manager", 2, posted.size)
            val postTimes = posted.associate { it.id to it.postTime }
            instrumentation.runOnMainSync { dispatch.invoke(model, snapshot) }
            assertEquals(postTimes, manager.activeNotifications.filter { it.id in ids }.associate { it.id to it.postTime })
            for (event in events) {
                assertFalse("FCM must not redispatch a foreground-delivered event",
                    ReservoirReminderCoordinator.tryMarkIotEventDispatched(context, device, event.eventId))
            }
            runBlocking {
                withTimeout(5000) {
                    while (history.getAllNotifications().count { it.plantId == "iot:$device" } != 2) delay(50)
                }
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            ids.forEach(manager::cancel)
            runBlocking { events.forEach { history.deleteNotification("iot_${device}_${it.eventId}") } }
            val seen = context.getSharedPreferences("spc_iot_seen_events", Context.MODE_PRIVATE)
            seen.edit().remove("seen_ordered_$device").remove("observed_ordered_$device").apply()
            settings.edit().putBoolean(AlertPreferences.KEY_IRRIGATION_RAIN, originalPreference).apply()
        }
    }
}
