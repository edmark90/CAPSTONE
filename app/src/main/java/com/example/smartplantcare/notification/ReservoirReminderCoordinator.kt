package com.example.smartplantcare.notification

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.smartplantcare.data.NotificationHistory
import com.example.smartplantcare.data.NotificationHistoryRepository
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class ReservoirReminderStage {
    NONE,
    IMMEDIATE_EMPTY,
    REMINDER_1H,
    REPEAT_3H,
    REFILLED
}

data class ReservoirEpisodeState(
    val episodeId: Long = 0L,
    val emptyStartedAtMs: Long = 0L,
    val immediateNotified: Boolean = false,
    val firstReminderNotified: Boolean = false,
    val repeatCountSent: Int = 0,
    val lastNotifiedAtMs: Long = 0L,
    val refilledNotified: Boolean = false
)

data class ReservoirNotificationAction(
    val stage: ReservoirReminderStage,
    val title: String = "",
    val message: String = "",
    val isCritical: Boolean = false,
    val nextWorkDelayMs: Long? = null,
    val nextState: ReservoirEpisodeState
)

/**
 * Pure, clock-injectable reservoir empty/reminder/refill notification state machine.
 * Enforces:
 * - Immediate alert once on confirmed empty.
 * - First reminder at +60 minutes (+ auto-paused note when automatic irrigation is enabled).
 * - Subsequent reminders every +180 minutes thereafter.
 * - Anti-backlog guarantee: if multiple intervals pass offline, at most ONE current reminder is
 *   emitted upon reconnection and the episode counter advances past missed intervals.
 * - Single refill confirmation once sufficient water is confirmed (reporting any remaining
 *   non-reservoir restriction such as active rain suspension or emergency stop).
 * - Zero empty/refill alerts emitted for sensor faults (`SENSOR_FAULT`).
 */
object ReservoirReminderPolicy {
    const val DEFAULT_FIRST_REMINDER_MS = 60L * 60_000L   // 60 minutes
    const val DEFAULT_REPEAT_REMINDER_MS = 180L * 60_000L // 180 minutes

    fun evaluateEmptyReminder(
        current: ReservoirEpisodeState,
        nowMs: Long,
        autoIrrigationEnabled: Boolean,
        isConfirmedEmpty: Boolean,
        isSensorFault: Boolean,
        episodeId: Long,
        firstReminderMs: Long = DEFAULT_FIRST_REMINDER_MS,
        repeatReminderMs: Long = DEFAULT_REPEAT_REMINDER_MS
    ): ReservoirNotificationAction {
        if (isSensorFault || !isConfirmedEmpty) {
            return ReservoirNotificationAction(
                stage = ReservoirReminderStage.NONE,
                nextWorkDelayMs = null,
                nextState = current
            )
        }

        val safeFirstMs = firstReminderMs.coerceAtLeast(1_000L)
        val safeRepeatMs = repeatReminderMs.coerceAtLeast(1_000L)
        val normalizedEpisodeId = if (episodeId > 0L) episodeId else {
            if (current.episodeId > 0L && !current.refilledNotified) current.episodeId else nowMs.coerceAtLeast(1L)
        }

        val state = if (current.episodeId != normalizedEpisodeId || current.emptyStartedAtMs <= 0L || current.refilledNotified) {
            ReservoirEpisodeState(
                episodeId = normalizedEpisodeId,
                emptyStartedAtMs = nowMs
            )
        } else {
            current
        }

        val elapsedMs = (nowMs - state.emptyStartedAtMs).coerceAtLeast(0L)

        // 1. Immediate empty alert (once per episode)
        if (!state.immediateNotified) {
            val next = state.copy(
                immediateNotified = true,
                lastNotifiedAtMs = nowMs
            )
            return ReservoirNotificationAction(
                stage = ReservoirReminderStage.IMMEDIATE_EMPTY,
                title = "Water Reservoir Empty",
                message = "Your water reservoir is empty. Please refill the tank to continue irrigation.",
                isCritical = true,
                nextWorkDelayMs = (safeFirstMs - elapsedMs).coerceAtLeast(1_000L),
                nextState = next
            )
        }

        // 2. First reminder at +60 minutes (once per episode)
        if (!state.firstReminderNotified) {
            if (elapsedMs >= safeFirstMs) {
                val elapsedAfterFirst = (elapsedMs - safeFirstMs).coerceAtLeast(0L)
                val skippedRepeats = (elapsedAfterFirst / safeRepeatMs).toInt()
                val nextDelay = safeRepeatMs - (elapsedAfterFirst % safeRepeatMs)
                val body = if (autoIrrigationEnabled) {
                    "Your water reservoir is still empty. Please refill the tank to restore irrigation. Automatic irrigation is temporarily paused."
                } else {
                    "Your water reservoir is still empty. Please refill the tank to restore irrigation."
                }
                return ReservoirNotificationAction(
                    stage = ReservoirReminderStage.REMINDER_1H,
                    title = "Reservoir Refill Reminder",
                    message = body,
                    isCritical = false,
                    nextWorkDelayMs = nextDelay.coerceAtLeast(1_000L),
                    nextState = state.copy(
                        firstReminderNotified = true,
                        repeatCountSent = skippedRepeats,
                        lastNotifiedAtMs = nowMs
                    )
                )
            }
            return ReservoirNotificationAction(
                stage = ReservoirReminderStage.NONE,
                nextWorkDelayMs = (safeFirstMs - elapsedMs).coerceAtLeast(1_000L),
                nextState = state
            )
        }

        // 3. Subsequent reminders every +180 minutes (no backlog bursts after offline intervals)
        val elapsedAfterFirst = (elapsedMs - safeFirstMs).coerceAtLeast(0L)
        val dueRepeatIndex = (elapsedAfterFirst / safeRepeatMs).toInt()
        val nextDelay = (safeRepeatMs - (elapsedAfterFirst % safeRepeatMs)).coerceAtLeast(1_000L)

        if (dueRepeatIndex > state.repeatCountSent) {
            return ReservoirNotificationAction(
                stage = ReservoirReminderStage.REPEAT_3H,
                title = "Water Refill Required",
                message = "Your reservoir is still empty. Please refill the water tank.",
                isCritical = false,
                nextWorkDelayMs = nextDelay,
                nextState = state.copy(
                    repeatCountSent = dueRepeatIndex,
                    lastNotifiedAtMs = nowMs
                )
            )
        }

        return ReservoirNotificationAction(
            stage = ReservoirReminderStage.NONE,
            nextWorkDelayMs = nextDelay,
            nextState = state
        )
    }

    fun evaluateRefillConfirmed(
        current: ReservoirEpisodeState,
        nowMs: Long,
        isConfirmedRefilled: Boolean,
        otherRestrictionReason: String? = null
    ): ReservoirNotificationAction {
        if (!isConfirmedRefilled || current.episodeId <= 0L || current.refilledNotified) {
            return ReservoirNotificationAction(
                stage = ReservoirReminderStage.NONE,
                nextWorkDelayMs = null,
                nextState = current
            )
        }
        val body = if (otherRestrictionReason.isNullOrBlank()) {
            "Water reservoir refilled. Irrigation is available again."
        } else {
            "Water reservoir refilled, but irrigation remains paused due to $otherRestrictionReason."
        }
        return ReservoirNotificationAction(
            stage = ReservoirReminderStage.REFILLED,
            title = "Water Reservoir Refilled",
            message = body,
            isCritical = false,
            nextWorkDelayMs = null,
            nextState = current.copy(
                refilledNotified = true,
                lastNotifiedAtMs = nowMs
            )
        )
    }
}

/**
 * Coordinates Android foreground live updates, FCM push deduplication, and background WorkManager
 * reminders for water reservoir empty / refill lifecycles across open, background, and killed app states.
 */
object ReservoirReminderCoordinator {
    private const val TAG = "SpcReservoirRemind"
    private const val REMINDER_PREFS = "spc_reservoir_reminders"
    private const val SEEN_EVENTS_PREFS = "spc_iot_seen_events"
    private const val KEY_ACTIVE_DEVICES = "active_empty_devices"
    private val lock = Any()

    fun workNameForDevice(deviceId: String): String = "spc_res_reminder_$deviceId"

    /**
     * Shared cross-path (FCM + ViewModel live listener) deduplication check for IoT event IDs.
     * Returns true ONLY the first time delivery is claimed for [eventId] on [deviceId].
     */
    fun tryMarkIotEventDispatched(context: Context, deviceId: String, eventId: String): Boolean {
        if (deviceId.isBlank() || eventId.isBlank()) return true
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(SEEN_EVENTS_PREFS, Context.MODE_PRIVATE)
            val key = "seen_ordered_$deviceId"
            val raw = prefs.getString(key, "").orEmpty()
            val ordered = LinkedHashSet<String>()
            if (raw.isNotBlank()) {
                raw.split('\n').forEach { id -> if (id.isNotBlank()) ordered.add(id) }
            }
            if (eventId in ordered) {
                return false
            }
            ordered.add(eventId)
            while (ordered.size > 200) {
                val oldest = ordered.firstOrNull() ?: break
                ordered.remove(oldest)
            }
            prefs.edit().putString(key, ordered.joinToString("\n")).apply()
            return true
        }
    }

    /**
     * Records an ESP32-originated reservoir event delivered via FCM or RTDB so WorkManager
     * never duplicates the same empty/reminder/refill stage.
     */
    fun recordEspReservoirEventDelivered(
        context: Context,
        deviceId: String,
        boxName: String,
        eventType: String,
        episodeId: Long = 0L,
        autoIrrigationEnabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (deviceId.isBlank()) return
        val normType = eventType.trim().uppercase()
        synchronized(lock) {
            val current = loadStateLocked(context, deviceId)
            when (normType) {
                "RESERVOIR_EMPTY", "RESERVOIR_CRITICAL" -> {
                    val nextEp = if (episodeId > 0L) episodeId else {
                        if (current.episodeId > 0L && !current.refilledNotified) current.episodeId else nowMs
                    }
                    val updated = if (current.episodeId != nextEp || current.refilledNotified) {
                        ReservoirEpisodeState(
                            episodeId = nextEp,
                            emptyStartedAtMs = nowMs,
                            immediateNotified = true,
                            lastNotifiedAtMs = nowMs
                        )
                    } else {
                        current.copy(immediateNotified = true, lastNotifiedAtMs = nowMs)
                    }
                    saveStateLocked(context, deviceId, boxName, updated, isActiveEmpty = true)
                    scheduleWorker(context, deviceId, boxName, ReservoirReminderPolicy.DEFAULT_FIRST_REMINDER_MS)
                }
                "RESERVOIR_REFILL_REMINDER" -> {
                    val base = if (current.emptyStartedAtMs > 0L && !current.refilledNotified) {
                        current
                    } else {
                        ReservoirEpisodeState(
                            episodeId = if (episodeId > 0L) episodeId else nowMs,
                            emptyStartedAtMs = (nowMs - ReservoirReminderPolicy.DEFAULT_FIRST_REMINDER_MS).coerceAtLeast(1L),
                            immediateNotified = true
                        )
                    }
                    val updated = if (!base.firstReminderNotified) {
                        base.copy(firstReminderNotified = true, lastNotifiedAtMs = nowMs)
                    } else {
                        base.copy(repeatCountSent = base.repeatCountSent + 1, lastNotifiedAtMs = nowMs)
                    }
                    saveStateLocked(context, deviceId, boxName, updated, isActiveEmpty = true)
                    scheduleWorker(context, deviceId, boxName, ReservoirReminderPolicy.DEFAULT_REPEAT_REMINDER_MS)
                }
                "RESERVOIR_REFILLED" -> {
                    val updated = current.copy(refilledNotified = true, lastNotifiedAtMs = nowMs)
                    saveStateLocked(context, deviceId, boxName, updated, isActiveEmpty = false)
                    cancelWorker(context, deviceId)
                }
                else -> Unit
            }
        }
        Log.d(TAG, "Recorded ESP reservoir event=$normType device=$deviceId auto=$autoIrrigationEnabled")
    }

    /**
     * Evaluates a verified live ESP32 snapshot to keep WorkManager reminders aligned even when
     * FCM is unavailable (Free Spark Plan) or the app is subsequently closed/killed.
     */
    fun onLiveReservoirStateObserved(
        context: Context,
        snapshot: LiveDeviceSnapshot,
        nowMs: Long = System.currentTimeMillis(),
        allowDirectNotification: Boolean = true,
        fromWorker: Boolean = false
    ) {
        val action = evaluateAndPersistLiveState(context, snapshot, nowMs, fromWorker) ?: return
        if (allowDirectNotification && action.stage != ReservoirReminderStage.NONE) {
            val boxName = snapshot.meta.displayName.ifBlank { "SmartPlantCare Box" }
            dispatchLocalReservoirNotification(context.applicationContext, snapshot.deviceId, boxName, action, nowMs)
        }
    }

    /**
     * Suspend variant for [ReservoirReminderWorker] so Room notification history persistence
     * completes deterministically before `doWork()` returns and WorkManager chains follow-up work
     * without self-cancelling the running worker.
     */
    suspend fun onLiveReservoirStateObservedSuspend(
        context: Context,
        snapshot: LiveDeviceSnapshot,
        nowMs: Long = System.currentTimeMillis(),
        allowDirectNotification: Boolean = true
    ) {
        val action = evaluateAndPersistLiveState(context, snapshot, nowMs, fromWorker = true) ?: return
        if (allowDirectNotification && action.stage != ReservoirReminderStage.NONE) {
            val boxName = snapshot.meta.displayName.ifBlank { "SmartPlantCare Box" }
            dispatchLocalReservoirNotificationSuspend(context.applicationContext, snapshot.deviceId, boxName, action, nowMs)
        }
    }

    private fun evaluateAndPersistLiveState(
        context: Context,
        snapshot: LiveDeviceSnapshot,
        nowMs: Long,
        fromWorker: Boolean
    ): ReservoirNotificationAction? {
        if (snapshot.isFromLocalCache) return null
        if (!IotDomainLogic.isDeviceOnlineFresh(snapshot, nowMs)) return null

        val appCtx = context.applicationContext
        val deviceId = snapshot.deviceId
        val boxName = snapshot.meta.displayName.ifBlank { "SmartPlantCare Box" }
        val sysState = IotDomainLogic.resolvedReservoirSystemState(snapshot.status, snapshot.telemetry, snapshot.config)
        val isSensorFault = sysState == "SENSOR_FAULT"
        val isConfirmedEmpty = sysState == "EMPTY" || sysState == "WAITING_FOR_REFILL"
        val isConfirmedRefilled = !isSensorFault && !isConfirmedEmpty &&
            sysState in setOf("NORMAL", "LOW_WATER", "REFILL_CONFIRMED")

        if (isSensorFault) {
            return null
        }

        synchronized(lock) {
            val current = loadStateLocked(appCtx, deviceId)
            return if (isConfirmedEmpty) {
                val action = ReservoirReminderPolicy.evaluateEmptyReminder(
                    current = current,
                    nowMs = nowMs,
                    autoIrrigationEnabled = snapshot.config.autoIrrigationEnabled,
                    isConfirmedEmpty = true,
                    isSensorFault = false,
                    episodeId = snapshot.status.emptyEpisodeId
                )
                saveStateLocked(appCtx, deviceId, boxName, action.nextState, isActiveEmpty = true)
                action.nextWorkDelayMs?.let { delayMs ->
                    scheduleWorker(appCtx, deviceId, boxName, delayMs, appendChain = fromWorker)
                }
                action
            } else if (isConfirmedRefilled) {
                val otherRestriction = nonReservoirRestrictionReason(snapshot)
                val action = ReservoirReminderPolicy.evaluateRefillConfirmed(
                    current = current,
                    nowMs = nowMs,
                    isConfirmedRefilled = true,
                    otherRestrictionReason = otherRestriction
                )
                saveStateLocked(appCtx, deviceId, boxName, action.nextState, isActiveEmpty = false)
                if (!fromWorker) {
                    cancelWorker(appCtx, deviceId)
                }
                action
            } else {
                null
            }
        }
    }

    fun dispatchLocalReservoirNotification(
        context: Context,
        deviceId: String,
        boxName: String,
        action: ReservoirNotificationAction,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val historyItem = postReservoirSystemNotificationAndBuildHistory(context, deviceId, boxName, action, nowMs)
            ?: return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                NotificationHistoryRepository(context.applicationContext).saveNotification(historyItem)
            }
        }
    }

    suspend fun dispatchLocalReservoirNotificationSuspend(
        context: Context,
        deviceId: String,
        boxName: String,
        action: ReservoirNotificationAction,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val historyItem = postReservoirSystemNotificationAndBuildHistory(context, deviceId, boxName, action, nowMs)
            ?: return
        runCatching {
            NotificationHistoryRepository(context.applicationContext).saveNotification(historyItem)
        }
    }

    private fun postReservoirSystemNotificationAndBuildHistory(
        context: Context,
        deviceId: String,
        boxName: String,
        action: ReservoirNotificationAction,
        nowMs: Long
    ): NotificationHistory? {
        if (action.stage == ReservoirReminderStage.NONE) return null
        val eventType = when (action.stage) {
            ReservoirReminderStage.IMMEDIATE_EMPTY -> "RESERVOIR_EMPTY"
            ReservoirReminderStage.REMINDER_1H, ReservoirReminderStage.REPEAT_3H -> "RESERVOIR_REFILL_REMINDER"
            ReservoirReminderStage.REFILLED -> "RESERVOIR_REFILLED"
            ReservoirReminderStage.NONE -> return null
        }
        if (!AlertPreferences.isEventAllowed(context, eventType)) return null

        val notifId = IotDomainLogic.stableNotificationId(deviceId, eventType, null)
        NotificationHelper.showIotDeviceAlert(
            context = context,
            notificationId = notifId,
            title = action.title,
            message = action.message,
            boxName = boxName,
            isCritical = action.isCritical
        )
        return NotificationHistory(
            id = "res_${deviceId}_${action.nextState.episodeId}_${action.stage.name}_${action.nextState.repeatCountSent}",
            plantId = "iot:$deviceId",
            plantName = boxName,
            plantImageUrl = "",
            day = 0,
            title = action.title,
            message = action.message,
            timestamp = nowMs,
            isRead = false,
            isCompleted = action.stage == ReservoirReminderStage.REFILLED
        )
    }

    fun rescheduleActiveRemindersOnBoot(context: Context) {
        val appCtx = context.applicationContext
        val nowMs = System.currentTimeMillis()
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_DEVICES, emptySet()).orEmpty()
            for (deviceId in activeIds) {
                val st = loadStateLocked(appCtx, deviceId)
                if (st.episodeId > 0L && !st.refilledNotified) {
                    val boxName = prefs.getString("box_$deviceId", "SmartPlantCare Box").orEmpty()
                    val eval = ReservoirReminderPolicy.evaluateEmptyReminder(
                        current = st,
                        nowMs = nowMs,
                        autoIrrigationEnabled = true,
                        isConfirmedEmpty = true,
                        isSensorFault = false,
                        episodeId = st.episodeId
                    )
                    val delayMs = if (eval.stage != ReservoirReminderStage.NONE) 15_000L
                    else (eval.nextWorkDelayMs ?: ReservoirReminderPolicy.DEFAULT_FIRST_REMINDER_MS)
                    scheduleWorker(appCtx, deviceId, boxName, delayMs)
                }
            }
        }
    }

    fun clearDeviceState(context: Context, deviceId: String) {
        if (deviceId.isBlank()) return
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
            val nextSet = prefs.getStringSet(KEY_ACTIVE_DEVICES, emptySet()).orEmpty().toMutableSet()
            nextSet.remove(deviceId)
            prefs.edit()
                .remove("ep_$deviceId")
                .remove("box_$deviceId")
                .putStringSet(KEY_ACTIVE_DEVICES, nextSet)
                .apply()
        }
        cancelWorker(appCtx, deviceId)
    }

    /**
     * Cancels all pending reservoir reminder workers and clears cached reminder/dedupe state.
     * Invoked on user sign-out to prevent previous account's reminders from firing for the next account.
     */
    fun clearAllDevices(context: Context) {
        val appCtx = context.applicationContext
        val activeIds: Set<String>
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
            activeIds = prefs.getStringSet(KEY_ACTIVE_DEVICES, emptySet()).orEmpty().toSet()
            prefs.edit().clear().apply()
            appCtx.getSharedPreferences(SEEN_EVENTS_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
        for (deviceId in activeIds) {
            cancelWorker(appCtx, deviceId)
        }
    }

    fun nonReservoirRestrictionReason(snapshot: LiveDeviceSnapshot): String? {
        val st = snapshot.status
        return when {
            st.emergencyStop || st.faultLockout -> "emergency stop lockout"
            !st.physicalLoadsEnabled -> "paused watering output in Device Settings"
            st.isOutdoor && st.rainSuspensionActive -> "active rain suspension"
            else -> null
        }
    }

    fun scheduleWorker(
        context: Context,
        deviceId: String,
        boxName: String,
        delayMs: Long,
        appendChain: Boolean = false
    ) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val input = Data.Builder()
                .putString(ReservoirReminderWorker.KEY_DEVICE_ID, deviceId)
                .putString(ReservoirReminderWorker.KEY_BOX_NAME, boxName)
                .build()
            val req = OneTimeWorkRequestBuilder<ReservoirReminderWorker>()
                .setInitialDelay(delayMs.coerceAtLeast(10_000L), TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .setInputData(input)
                .build()
            val policy = if (appendChain) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(workNameForDevice(deviceId), policy, req)
        }.onFailure { err ->
            Log.w(TAG, "Failed to schedule reservoir reminder worker for $deviceId: ${err.message}")
        }
    }

    fun cancelWorker(context: Context, deviceId: String) {
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(workNameForDevice(deviceId))
        }
    }

    private fun loadStateLocked(context: Context, deviceId: String): ReservoirEpisodeState {
        val prefs = context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("ep_$deviceId", null) ?: return ReservoirEpisodeState()
        return runCatching {
            val o = JSONObject(raw)
            ReservoirEpisodeState(
                episodeId = o.optLong("episodeId", 0L),
                emptyStartedAtMs = o.optLong("emptyStartedAtMs", 0L),
                immediateNotified = o.optBoolean("immediateNotified", false),
                firstReminderNotified = o.optBoolean("firstReminderNotified", false),
                repeatCountSent = o.optInt("repeatCountSent", 0),
                lastNotifiedAtMs = o.optLong("lastNotifiedAtMs", 0L),
                refilledNotified = o.optBoolean("refilledNotified", false)
            )
        }.getOrDefault(ReservoirEpisodeState())
    }

    private fun saveStateLocked(
        context: Context,
        deviceId: String,
        boxName: String,
        state: ReservoirEpisodeState,
        isActiveEmpty: Boolean
    ) {
        val prefs = context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
        val json = JSONObject().apply {
            put("episodeId", state.episodeId)
            put("emptyStartedAtMs", state.emptyStartedAtMs)
            put("immediateNotified", state.immediateNotified)
            put("firstReminderNotified", state.firstReminderNotified)
            put("repeatCountSent", state.repeatCountSent)
            put("lastNotifiedAtMs", state.lastNotifiedAtMs)
            put("refilledNotified", state.refilledNotified)
        }.toString()
        val nextSet = prefs.getStringSet(KEY_ACTIVE_DEVICES, emptySet()).orEmpty().toMutableSet()
        if (isActiveEmpty && !state.refilledNotified) {
            nextSet.add(deviceId)
        } else {
            nextSet.remove(deviceId)
        }
        prefs.edit()
            .putString("ep_$deviceId", json)
            .putString("box_$deviceId", boxName)
            .putStringSet(KEY_ACTIVE_DEVICES, nextSet)
            .apply()
    }
}
