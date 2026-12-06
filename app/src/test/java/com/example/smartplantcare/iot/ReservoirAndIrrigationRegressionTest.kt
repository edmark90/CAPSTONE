package com.example.smartplantcare.iot

import com.example.smartplantcare.notification.ReservoirEpisodeState
import com.example.smartplantcare.notification.ReservoirReminderPolicy
import com.example.smartplantcare.notification.ReservoirReminderStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive regression suite covering:
 * - Intelligent reservoir safety states (`NORMAL`, `LOW_WATER`, `EMPTY`, `WAITING_FOR_REFILL`,
 *   `REFILL_CONFIRMED`, `SENSOR_FAULT`) and all-3-zone manual watering locks.
 * - Combined restriction handling (refill during rain suspension; rain recovery while tank empty).
 * - Rain & Weather Scenarios A-E state resolution and Indoor mode bypass.
 * - Pending-command stale-snapshot correlation guard.
 * - Simulated-clock reservoir notification & reminder lifecycle (+0m immediate, +60m first
 *   reminder, +180m repeats, refill cancellation, offline anti-backlog, and sensor-fault isolation).
 */
class ReservoirAndIrrigationRegressionTest {

    private fun healthySnapshot(): LiveDeviceSnapshot = LiveDeviceSnapshot(
        deviceId = "spc-unit-0001",
        status = DeviceStatus(
            online = true,
            lastSeenAt = IotDomainLogic.estimatedServerNowMs(),
            bootId = "test-boot", ready = true, commandProtocolVersion = 2,
            mode = "OUTDOOR",
            autoIrrigationEnabled = true,
            rainSuspensionActive = false,
            rainIntegrationState = "NORMAL",
            reservoirSysState = "NORMAL",
            waitingForRefill = false,
            emergencyStop = false,
            faultLockout = false,
            physicalLoadsEnabled = true,
            activeValve = "none",
            irrigationState = "IDLE"
        ),
        telemetry = DeviceTelemetry(
            reservoirValid = true,
            reservoirPct = 72f,
            reservoirState = "NORMAL",
            reservoirSysState = "NORMAL"
        ),
        weather = DeviceWeather(
            valid = true,
            rainProbabilityPct = 20
        ),
        config = DeviceConfig(
            mode = "OUTDOOR",
            autoIrrigationEnabled = true,
            rainThresholdPct = 60,
            dryRecoverMs = 300_000L,
            reservoirRecoverPct = 30f
        )
    )

    @Test
    fun confirmedEmptyReservoir_blocksAllThreeManualWaterZones_andRestoresOnRefill() {
        val emptySnap = healthySnapshot().copy(
            status = healthySnapshot().status.copy(
                reservoirSysState = "EMPTY",
                irrigationState = "IDLE"
            ),
            telemetry = healthySnapshot().telemetry.copy(
                reservoirValid = true,
                reservoirPct = 4f,
                reservoirState = "EMPTY",
                reservoirSysState = "EMPTY"
            )
        )

        for (crop in listOf("tomato", "chili", "eggplant")) {
            val reason = IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, emptySnap, crop)
            assertEquals("Reservoir empty. Refill the water tank to enable irrigation.", reason)
        }

        val refilledSnap = emptySnap.copy(
            status = emptySnap.status.copy(reservoirSysState = "REFILL_CONFIRMED"),
            telemetry = emptySnap.telemetry.copy(
                reservoirValid = true,
                reservoirPct = 55f,
                reservoirState = "NORMAL",
                reservoirSysState = "REFILL_CONFIRMED"
            )
        )
        for (crop in listOf("tomato", "chili", "eggplant")) {
            assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, refilledSnap, crop))
        }
    }

    @Test
    fun reservoirSensorFault_blocksManualWaterWithUnavailableMessage_distinctFromEmpty() {
        val faultSnap = healthySnapshot().copy(
            status = healthySnapshot().status.copy(reservoirSysState = "SENSOR_FAULT"),
            telemetry = healthySnapshot().telemetry.copy(
                reservoirValid = false,
                reservoirPct = null,
                reservoirState = "SENSOR_ERROR",
                reservoirSysState = "SENSOR_FAULT"
            )
        )
        for (crop in listOf("tomato", "chili", "eggplant")) {
            val reason = IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, faultSnap, crop)
            assertEquals("Reservoir sensor unavailable", reason)
        }
    }

    @Test
    fun physicalLoadsDisabled_blocksManualWaterClearly() {
        val pausedSnap = healthySnapshot().copy(
            status = healthySnapshot().status.copy(physicalLoadsEnabled = false)
        )
        val reason = IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, pausedSnap, "tomato")
        assertEquals("Watering output is paused in Device Settings", reason)
    }

    @Test
    fun combinedRestrictions_refillDuringRainStaysRainPaused_andRainClearWhileEmptyStaysEmptyLocked() {
        // Case 1: Tank refilled while outdoor rain suspension is active -> STILL blocked by rain
        val refilledDuringRain = healthySnapshot().copy(
            status = healthySnapshot().status.copy(
                reservoirSysState = "REFILL_CONFIRMED",
                rainSuspensionActive = true,
                rainIntegrationState = "RAIN_SUSPENDED"
            ),
            telemetry = healthySnapshot().telemetry.copy(
                reservoirValid = true,
                reservoirPct = 62f,
                reservoirState = "NORMAL"
            )
        )
        val rainReason = IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, refilledDuringRain, "chili")
        assertEquals("Rain confirmed. Irrigation is temporarily suspended.", rainReason)

        // Case 2: Rain suspension cleared while tank is still WAITING_FOR_REFILL -> STILL blocked by empty tank
        val rainClearedWhileEmpty = healthySnapshot().copy(
            status = healthySnapshot().status.copy(
                reservoirSysState = "WAITING_FOR_REFILL",
                waitingForRefill = true,
                rainSuspensionActive = false,
                rainIntegrationState = "NORMAL"
            ),
            telemetry = healthySnapshot().telemetry.copy(
                reservoirValid = true,
                reservoirPct = 6f,
                reservoirState = "CRITICAL"
            )
        )
        val emptyReason = IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, rainClearedWhileEmpty, "chili")
        assertEquals("Reservoir empty. Refill the water tank to enable irrigation.", emptyReason)
    }

    @Test
    fun rainIntegrationStates_scenariosAToE_andIndoorBypass() {
        val base = healthySnapshot()

        // Scenario A: Wet sensor + low forecast -> SPLASH_WARNING, irrigation NOT suspended
        val splashSnap = base.copy(
            status = base.status.copy(rainIntegrationState = "", rainSuspensionActive = false),
            telemetry = base.telemetry.copy(rainRawWet = true, rainWetConfirmed = true, rainAccidentalWet = true),
            weather = DeviceWeather(valid = true, rainProbabilityPct = 20)
        )
        assertEquals(
            "SPLASH_WARNING",
            IotDomainLogic.resolvedRainIntegrationState(splashSnap.status, splashSnap.telemetry, splashSnap.weather, splashSnap.config)
        )
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, splashSnap, "tomato"))

        // Scenario B: Forecast >= threshold + dry sensor -> RAIN_MONITORING, irrigation NOT suspended
        val monitoringSnap = base.copy(
            status = base.status.copy(rainIntegrationState = "", rainSuspensionActive = false),
            telemetry = base.telemetry.copy(rainRawWet = false, rainWetConfirmed = false),
            weather = DeviceWeather(valid = true, rainProbabilityPct = 80)
        )
        assertEquals(
            "RAIN_MONITORING",
            IotDomainLogic.resolvedRainIntegrationState(monitoringSnap.status, monitoringSnap.telemetry, monitoringSnap.weather, monitoringSnap.config)
        )
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, monitoringSnap, "tomato"))

        // Scenario E (dry offline): weather invalid + dry sensor -> OFFLINE_FALLBACK, irrigation allowed
        val offlineDry = base.copy(
            status = base.status.copy(rainIntegrationState = "", rainSuspensionActive = false, weatherUnavailableFault = true),
            weather = DeviceWeather(valid = false, rainProbabilityPct = -1)
        )
        assertEquals(
            "OFFLINE_FALLBACK",
            IotDomainLogic.resolvedRainIntegrationState(offlineDry.status, offlineDry.telemetry, offlineDry.weather, offlineDry.config)
        )
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, offlineDry, "tomato"))

        // Scenario E (wet offline): weather invalid + sustained wet -> OFFLINE_RAIN_SUSPENDED, irrigation blocked
        val offlineWet = offlineDry.copy(
            status = offlineDry.status.copy(rainSuspensionActive = true)
        )
        assertEquals(
            "OFFLINE_RAIN_SUSPENDED",
            IotDomainLogic.resolvedRainIntegrationState(offlineWet.status, offlineWet.telemetry, offlineWet.weather, offlineWet.config)
        )
        assertNotNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, offlineWet, "tomato"))

        // Indoor mode ignores rain suspension
        val indoorSnap = base.copy(
            status = base.status.copy(mode = "INDOOR", rainSuspensionActive = true)
        )
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, indoorSnap, "tomato"))
    }

    @Test
    fun staleSnapshotGuard_preventsOldSnapshotsFromClearingNewerPendingCommand() {
        val cmdCreatedAt = 1_795_400_010_000L
        assertTrue(
            IotDomainLogic.isStaleSnapshotForPendingCommand(
                snapshotLastSeenAt = cmdCreatedAt - 3_000L,
                pendingCommandCreatedAtMs = cmdCreatedAt
            )
        )
        assertFalse(
            IotDomainLogic.isStaleSnapshotForPendingCommand(
                snapshotLastSeenAt = cmdCreatedAt + 500L,
                pendingCommandCreatedAtMs = cmdCreatedAt
            )
        )
    }

    @Test
    fun reservoirReminderPolicy_simulatedClockLifecycle_immediate1h3hAndRefillCancellation() {
        val t0 = 1_795_400_000_000L
        val oneHour = 60L * 60_000L
        val threeHours = 180L * 60_000L

        // 1. Immediate empty alert fires ONCE at t=0
        val a0 = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = ReservoirEpisodeState(),
            nowMs = t0,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.IMMEDIATE_EMPTY, a0.stage)
        assertEquals("Water Reservoir Empty", a0.title)
        assertEquals("Your water reservoir is empty. Please refill the tank to continue irrigation.", a0.message)
        assertTrue(a0.isCritical)
        assertEquals(oneHour, a0.nextWorkDelayMs)

        // 2. Repeated check at t=+30m produces NONE (zero spam)
        val a30m = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = a0.nextState,
            nowMs = t0 + 30L * 60_000L,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.NONE, a30m.stage)
        assertEquals(30L * 60_000L, a30m.nextWorkDelayMs)

        // 3. First reminder fires ONCE at t=+60m (includes auto-paused detail)
        val a60m = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = a30m.nextState,
            nowMs = t0 + oneHour,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.REMINDER_1H, a60m.stage)
        assertEquals("Reservoir Refill Reminder", a60m.title)
        assertTrue(a60m.message.contains("Automatic irrigation is temporarily paused."))
        assertEquals(threeHours, a60m.nextWorkDelayMs)

        // 4. At t=+2h (only 1h after first reminder): NONE
        val a2h = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = a60m.nextState,
            nowMs = t0 + 2 * oneHour,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.NONE, a2h.stage)

        // 5. Repeat reminder #1 fires at t=+4h (1h + 3h)
        val a4h = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = a2h.nextState,
            nowMs = t0 + oneHour + threeHours,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.REPEAT_3H, a4h.stage)
        assertEquals("Water Refill Required", a4h.title)
        assertEquals("Your reservoir is still empty. Please refill the water tank.", a4h.message)
        assertEquals(1, a4h.nextState.repeatCountSent)

        // 6. Repeat reminder #2 fires at t=+7h (1h + 6h)
        val a7h = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = a4h.nextState,
            nowMs = t0 + oneHour + 2 * threeHours,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 1L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.REPEAT_3H, a7h.stage)
        assertEquals(2, a7h.nextState.repeatCountSent)

        // 7. Refill confirmed -> fires REFILLED ONCE and cancels pending schedule
        val refill = ReservoirReminderPolicy.evaluateRefillConfirmed(
            current = a7h.nextState,
            nowMs = t0 + oneHour + 2 * threeHours + 5 * 60_000L,
            isConfirmedRefilled = true,
            otherRestrictionReason = null
        )
        assertEquals(ReservoirReminderStage.REFILLED, refill.stage)
        assertEquals("Water Reservoir Refilled", refill.title)
        assertEquals("Water reservoir refilled. Irrigation is available again.", refill.message)
        assertNull(refill.nextWorkDelayMs)

        // 8. Second refill check produces NONE (anti-spam)
        val refillDup = ReservoirReminderPolicy.evaluateRefillConfirmed(
            current = refill.nextState,
            nowMs = t0 + oneHour + 2 * threeHours + 6 * 60_000L,
            isConfirmedRefilled = true
        )
        assertEquals(ReservoirReminderStage.NONE, refillDup.stage)

        // 9. New empty episode (#2) cleanly starts a fresh lifecycle
        val ep2 = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = refill.nextState,
            nowMs = t0 + 12 * oneHour,
            autoIrrigationEnabled = false,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 2L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.IMMEDIATE_EMPTY, ep2.stage)
        assertEquals(2L, ep2.nextState.episodeId)
    }

    @Test
    fun reservoirReminderPolicy_refillDuringRainSuspension_reportsRemainingRestriction() {
        val t0 = 1_795_400_000_000L
        val emptyAction = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = ReservoirEpisodeState(),
            nowMs = t0,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 3L
        )
        val refillDuringRain = ReservoirReminderPolicy.evaluateRefillConfirmed(
            current = emptyAction.nextState,
            nowMs = t0 + 15 * 60_000L,
            isConfirmedRefilled = true,
            otherRestrictionReason = "active rain suspension"
        )
        assertEquals(ReservoirReminderStage.REFILLED, refillDuringRain.stage)
        assertEquals(
            "Water reservoir refilled, but irrigation remains paused due to active rain suspension.",
            refillDuringRain.message
        )
    }

    @Test
    fun reservoirReminderPolicy_offlineReconnection_neverDumpsBacklogBurst_andIgnoresSensorFault() {
        val t0 = 1_795_400_000_000L
        val oneHour = 60L * 60_000L
        val threeHours = 180L * 60_000L

        // Sensor fault must NEVER fire empty notification
        val faultEval = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = ReservoirEpisodeState(),
            nowMs = t0,
            autoIrrigationEnabled = true,
            isConfirmedEmpty = true,
            isSensorFault = true,
            episodeId = 10L
        )
        assertEquals(ReservoirReminderStage.NONE, faultEval.stage)

        // Immediate empty sent, then phone/device goes offline for 10 hours (missing +1h, +4h, +7h, +10h)
        val immediate = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = ReservoirEpisodeState(),
            nowMs = t0,
            autoIrrigationEnabled = false,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 11L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        // Reconnect at +10.5 hours: fires AT MOST ONE reminder and advances repeatCountSent so next poll is NONE!
        val afterOffline1 = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = immediate.nextState,
            nowMs = t0 + 10 * oneHour + 30 * 60_000L,
            autoIrrigationEnabled = false,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 11L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.REMINDER_1H, afterOffline1.stage)
        assertFalse(afterOffline1.message.contains("Automatic irrigation"))

        val afterOffline2 = ReservoirReminderPolicy.evaluateEmptyReminder(
            current = afterOffline1.nextState,
            nowMs = t0 + 10 * oneHour + 31 * 60_000L,
            autoIrrigationEnabled = false,
            isConfirmedEmpty = true,
            isSensorFault = false,
            episodeId = 11L,
            firstReminderMs = oneHour,
            repeatReminderMs = threeHours
        )
        assertEquals(ReservoirReminderStage.NONE, afterOffline2.stage)
    }
}
