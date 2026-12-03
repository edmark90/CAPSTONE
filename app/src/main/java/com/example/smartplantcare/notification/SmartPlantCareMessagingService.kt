package com.example.smartplantcare.notification

import android.content.Context
import android.util.Log
import com.example.smartplantcare.data.NotificationHistory
import com.example.smartplantcare.data.NotificationHistoryRepository
import com.example.smartplantcare.iot.AccessRevocationEvent
import com.example.smartplantcare.iot.RevocationEventCoordinator
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.Locale

/**
 * Handles high-priority data-only Firebase Cloud Messaging pushes in foreground, background,
 * and killed states:
 * - `ACCESS_REVOKED`: verifies active account, clears cached device data if not superseded,
 *   saves deduplicated in-app NotificationHistory, shows safe system notification, and notifies
 *   any active ViewModel immediately.
 * - IoT device alerts (`onDeviceEventCreated`): displays system alert via [NotificationHelper].
 */
class SmartPlantCareMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        serviceScope.launch {
            FcmTokenManager.registerTokenForUser(applicationContext, uid, token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        if (data.isEmpty()) return

        val type = data["type"].orEmpty()
        if (type == NotificationHelper.TYPE_ACCESS_REVOKED) {
            handleAccessRevokedPush(data)
        } else if (data.containsKey("eventId") && data.containsKey("deviceId")) {
            handleIotAlertPush(data)
        }
    }

    private fun handleAccessRevokedPush(data: Map<String, String>) {
        val currentUid = FirebaseAuth.getInstance().currentUser?.uid
        val targetUid = data["targetUid"].orEmpty()
        // Strictly require non-blank matching targetUid so revocations never leak across accounts
        if (currentUid.isNullOrBlank() || targetUid.isBlank() || targetUid != currentUid) {
            Log.d(TAG, "Ignoring ACCESS_REVOKED push for non-active or unspecified account.")
            return
        }

        val eventId = data["eventId"].orEmpty()
        val deviceId = data["deviceId"].orEmpty()
        if (eventId.isBlank() || deviceId.isBlank()) return

        val deviceName = data["deviceName"]?.takeIf { it.isNotBlank() } ?: "SmartPlantCare Box"
        val ownerUid = data["ownerUid"].orEmpty()
        val ownerName = data["ownerName"]?.takeIf { it.isNotBlank() } ?: "Device Owner"
        val revokedAt = data["revokedAt"]?.toLongOrNull() ?: System.currentTimeMillis()
        val title = data["title"]?.takeIf { it.isNotBlank() } ?: "Monitoring Access Removed"
        val body = data["body"]?.takeIf { it.isNotBlank() }
            ?: "$ownerName has removed your monitoring access to $deviceName."

        val event = AccessRevocationEvent(
            eventId = eventId,
            deviceId = deviceId,
            deviceName = deviceName,
            ownerUid = ownerUid,
            ownerName = ownerName,
            revokedAt = revokedAt,
            acknowledged = false
        )

        // Immediately clear cached snapshot & link if not superseded by newer re-authorization;
        // if superseded, abort completely so stale push does not disconnect or notify the user.
        val superseded = clearCachedDeviceIfNotSuperseded(currentUid, deviceId, revokedAt)
        if (superseded) {
            Log.d(TAG, "Ignoring superseded ACCESS_REVOKED push for $deviceId")
            return
        }

        // Stop background reservoir reminders for the revoked device immediately
        ReservoirReminderCoordinator.clearDeviceState(applicationContext, deviceId)

        // Emit live event so foreground ViewModel immediately disconnects listeners & shows dialog
        RevocationEventCoordinator.emitLiveEvent(event)

        // Post deduplicated system push notification
        if (RevocationEventCoordinator.tryMarkPushShown(applicationContext, currentUid, eventId)) {
            NotificationHelper.showAccessRevokedNotification(
                context = applicationContext,
                eventId = eventId,
                deviceId = deviceId,
                title = title,
                message = body
            )
        }

        // Persist deduplicated in-app notification history record with bounded wait so OS won't kill write
        if (RevocationEventCoordinator.tryMarkHistorySaved(applicationContext, currentUid, eventId)) {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(4_500L) {
                    runCatching {
                        NotificationHistoryRepository(applicationContext).saveNotification(
                            NotificationHistory(
                                id = RevocationEventCoordinator.notificationHistoryId(eventId),
                                plantId = "",
                                plantName = deviceName,
                                plantImageUrl = "",
                                day = 0,
                                title = title,
                                message = body,
                                timestamp = revokedAt,
                                isRead = false,
                                isCompleted = true
                            )
                        )
                    }.onFailure {
                        Log.e(TAG, "Failed to persist ACCESS_REVOKED notification history", it)
                    }
                }
            }
        }
    }

    /** Returns true if the revocation is superseded by a newer re-authorization of [deviceId]. */
    private fun clearCachedDeviceIfNotSuperseded(uid: String, deviceId: String, revokedAt: Long): Boolean {
        return runCatching {
            val cachePrefs = applicationContext.getSharedPreferences("spc_iot_fast_cache", Context.MODE_PRIVATE)
            val rawLinks = cachePrefs.getString("links_$uid", null)
            if (!rawLinks.isNullOrBlank()) {
                val arr = JSONArray(rawLinks)
                val filtered = JSONArray()
                var superseded = false
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("deviceId", "")
                    if (id == deviceId) {
                        val addedAt = obj.optLong("addedAt", 0L)
                        if (addedAt > revokedAt) {
                            superseded = true
                            filtered.put(obj)
                        }
                    } else {
                        filtered.put(obj)
                    }
                }
                if (superseded) {
                    return@runCatching true
                }
                val editor = cachePrefs.edit()
                    .putString("links_$uid", filtered.toString())
                    .remove("snap_${uid}_$deviceId")
                if (cachePrefs.getString("active_$uid", null) == deviceId) {
                    editor.remove("active_$uid")
                }
                editor.apply()
            } else {
                cachePrefs.edit().remove("snap_${uid}_$deviceId").apply()
            }
            false
        }.getOrDefault(false)
    }

    private fun isDeviceCachedForAccount(uid: String, deviceId: String): Boolean {
        return runCatching {
            val cachePrefs = applicationContext.getSharedPreferences("spc_iot_fast_cache", Context.MODE_PRIVATE)
            val rawLinks = cachePrefs.getString("links_$uid", null)
            // If no links have been cached yet for this fresh sign-in, allow only if targetUid matched
            if (rawLinks.isNullOrBlank()) return@runCatching true
            val arr = JSONArray(rawLinks)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("deviceId", "") == deviceId) return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    private fun handleIotAlertPush(data: Map<String, String>) {
        val currentUid = FirebaseAuth.getInstance().currentUser?.uid
        if (currentUid.isNullOrBlank()) return

        val targetUid = data["targetUid"].orEmpty()
        if (targetUid.isNotBlank() && targetUid != currentUid) {
            Log.d(TAG, "Ignoring IoT alert push targeted to a different account.")
            return
        }

        val deviceId = data["deviceId"].orEmpty()
        if (deviceId.isBlank()) return
        if (!isDeviceCachedForAccount(currentUid, deviceId)) {
            Log.d(TAG, "Ignoring IoT alert push for device $deviceId not linked to active account.")
            return
        }

        val eventType = data["type"].orEmpty()
        val normEventType = eventType.trim().uppercase(Locale.ROOT)
        val eventId = data["eventId"].orEmpty()
        val title = data["title"]?.takeIf { it.isNotBlank() } ?: "Smart Plant Care Alert"
        val body = data["body"].orEmpty()
        val severity = data["severity"].orEmpty()
        val boxName = data["deviceName"]?.takeIf { it.isNotBlank() } ?: "SmartPlantCare Box"
        val createdAt = data["createdAt"]?.toLongOrNull() ?: System.currentTimeMillis()
        val emptyEpisodeId = data["emptyEpisodeId"]?.toLongOrNull() ?: 0L
        if (body.isBlank()) return

        // Always update reservoir reminder state on RESERVOIR_REFILLED even if user muted reservoir notifications,
        // so background WorkManager reminders stop cleanly once the tank is refilled.
        val isReservoirLifecycle = normEventType in setOf(
            "RESERVOIR_EMPTY",
            "RESERVOIR_CRITICAL",
            "RESERVOIR_REFILL_REMINDER",
            "RESERVOIR_REFILLED"
        )
        if (normEventType == "RESERVOIR_REFILLED") {
            ReservoirReminderCoordinator.recordEspReservoirEventDelivered(
                context = applicationContext,
                deviceId = deviceId,
                boxName = boxName,
                eventType = normEventType,
                episodeId = emptyEpisodeId
            )
        }

        if (!AlertPreferences.isEventAllowed(applicationContext, eventType)) return

        // Share deduplication ledger with foreground ViewModel & WorkManager so no duplicate fires
        if (eventId.isNotBlank() &&
            !ReservoirReminderCoordinator.tryMarkIotEventDispatched(applicationContext, deviceId, eventId)
        ) {
            return
        }

        if (isReservoirLifecycle && normEventType != "RESERVOIR_REFILLED") {
            ReservoirReminderCoordinator.recordEspReservoirEventDelivered(
                context = applicationContext,
                deviceId = deviceId,
                boxName = boxName,
                eventType = normEventType,
                episodeId = emptyEpisodeId
            )
        }

        val notifId = com.example.smartplantcare.iot.IotDomainLogic.stableNotificationId(
            deviceId = deviceId,
            eventType = eventType,
            crop = data["crop"]
        )
        NotificationHelper.showIotDeviceAlert(
            context = applicationContext,
            notificationId = notifId,
            title = title,
            message = body,
            boxName = boxName,
            isCritical = severity.equals("critical", ignoreCase = true)
        )

        // Persist FCM-delivered IoT alert into Room NotificationHistory so killed-app pushes appear in-app
        if (eventId.isNotBlank()) {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(4_500L) {
                    runCatching {
                        NotificationHistoryRepository(applicationContext).saveNotification(
                            NotificationHistory(
                                id = "iot_${deviceId}_$eventId",
                                plantId = "iot:$deviceId",
                                plantName = boxName,
                                plantImageUrl = "",
                                day = 0,
                                title = title,
                                message = body,
                                timestamp = createdAt,
                                isRead = false,
                                isCompleted = normEventType == "RESERVOIR_REFILLED"
                            )
                        )
                    }.onFailure {
                        Log.w(TAG, "Failed to persist FCM IoT alert history: ${it.message}")
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "SpcMessagingService"
    }
}
