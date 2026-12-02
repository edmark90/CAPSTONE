package com.example.smartplantcare.notification

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.iot.IotFirebaseRepository
import com.google.firebase.auth.FirebaseAuth

/**
 * Background WorkManager worker that verifies live ESP32 water reservoir status even when the
 * mobile app is backgrounded or closed:
 * - Posts the +60 min and +180 min refill reminders while the tank remains confirmed empty.
 * - Automatically cancels pending reminders and posts the refill confirmation if refilled.
 * - Never fires false empty alerts when the sensor is in `SENSOR_FAULT` or device is offline.
 */
class ReservoirReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val deviceId = inputData.getString(KEY_DEVICE_ID).orEmpty()
        val fallbackBoxName = inputData.getString(KEY_BOX_NAME).orEmpty().ifBlank { "SmartPlantCare Box" }
        if (deviceId.isBlank()) return Result.success()
        if (FirebaseAuth.getInstance().currentUser == null) return Result.success()

        val repo = IotFirebaseRepository()
        val snapshot = repo.fetchDeviceSnapshotViaRest(deviceId = deviceId).getOrNull()
        if (snapshot == null) {
            Log.d(TAG, "Reservoir worker could not reach live snapshot for $deviceId; retrying later.")
            return Result.retry()
        }

        val nowMs = System.currentTimeMillis()
        if (!IotDomainLogic.isDeviceOnlineFresh(snapshot, nowMs)) {
            // Re-check cleanly later without firing stale/offline false alarms
            ReservoirReminderCoordinator.scheduleWorker(
                context = applicationContext,
                deviceId = deviceId,
                boxName = snapshot.meta.displayName.ifBlank { fallbackBoxName },
                delayMs = 30L * 60_000L
            )
            return Result.success()
        }

        ReservoirReminderCoordinator.onLiveReservoirStateObserved(
            context = applicationContext,
            snapshot = snapshot,
            nowMs = nowMs,
            allowDirectNotification = true
        )
        return Result.success()
    }

    companion object {
        private const val TAG = "SpcReservoirWorker"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_BOX_NAME = "box_name"
    }
}
