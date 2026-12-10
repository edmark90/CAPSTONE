package com.example.smartplantcare.iot

import org.junit.Assert.*
import org.junit.Test

class IrrigationCommandProtocolTest {
    private val now = IotDomainLogic.estimatedServerNowMs()
    private fun ready() = LiveDeviceSnapshot(
        deviceId = "test",
        status = DeviceStatus(online = true, lastSeenAt = now, bootId = "boot-a",
            ready = true, commandProtocolVersion = 2, reservoirSysState = "NORMAL"),
        telemetry = DeviceTelemetry(reservoirValid = true, reservoirPct = 80f, reservoirState = "NORMAL")
    )

    @Test fun admissionRequiresFreshReadyCompatibleHardware() {
        val snapshot = ready()
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, snapshot, "tomato"))
        for (status in listOf(snapshot.status.copy(online = false), snapshot.status.copy(ready = false),
            snapshot.status.copy(lastSeenAt = now - 11_000), snapshot.status.copy(bootId = ""),
            snapshot.status.copy(commandProtocolVersion = 0))) {
            assertNotNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, snapshot.copy(status = status), "tomato"))
        }
        assertNotNull(IotDomainLogic.manualWaterLockReason(DeviceRole.VIEWER, snapshot, "tomato"))
        assertNotNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, snapshot.copy(isFromLocalCache = true), "tomato"))
    }

    @Test fun delayedAndOutOfOrderReportsCannotRegressExecution() {
        val id = "command"
        val running = CommandResult(id, "RUNNING", "Pump activated", now)
        val lateAck = CommandResult(id, "ACKNOWLEDGED", "Late network response", now + 1000)
        assertEquals(running, IotDomainLogic.mergeCommandResults(mapOf(id to running), mapOf(id to lateAck))[id])
        for (terminal in listOf("COMPLETED", "FAILED", "CANCELLED", "EXPIRED", "DONE", "ABORTED")) {
            val finished = running.copy(state = terminal, updatedAt = now + 2000)
            assertEquals(finished, IotDomainLogic.mergeCommandResults(mapOf(id to finished), mapOf(id to lateAck))[id])
            assertEquals(finished, IotDomainLogic.mergeCommandResults(mapOf(id to finished), mapOf(id to running.copy(updatedAt = now + 4000)))[id])
        }
    }

    @Test fun resultArrivingBeforeStatusDoesNotReplaceFreshHardwareWithOldRestData() {
        val current = ready().copy(status = ready().status.copy(pumpState = "ON", activeCommandId = "new"))
        val completed = CommandResult("old", "COMPLETED", "Completed", now + 10)
        val delayed = current.copy(status = current.status.copy(lastSeenAt = now - 2000,
            pumpState = "OFF", bootId = "previous-boot"), commandResults = mapOf("old" to completed))
        val merged = IotDomainLogic.reconcileLiveSnapshot(delayed, current)
        assertEquals(current.status, merged.status)
        assertEquals(completed, merged.commandResults["old"])
    }

    @Test fun independentCommandIdsAndTerminalResultsSurviveMissingSnapshotEntries() {
        val completed = CommandResult("one", "COMPLETED", "4s completed", now)
        val running = CommandResult("two", "RUNNING", "8s started", now + 1000)
        val merged = IotDomainLogic.mergeCommandResults(mapOf("one" to completed), mapOf("two" to running))
        assertEquals(2, merged.size)
        assertEquals(completed, merged["one"])
        assertEquals(merged, IotDomainLogic.mergeCommandResults(merged, emptyMap()))
    }

    @Test fun liveReadingsAndPumpStatusCanAdvanceIndependently() {
        val live = ready().let {
            it.copy(telemetry = it.telemetry.copy(updatedAt = now, temperatureC = 28f))
        }
        val telemetryOnly = live.copy(
            status = live.status.copy(lastSeenAt = now - 1_000, pumpState = "ON"),
            telemetry = live.telemetry.copy(updatedAt = now + 1_000, temperatureC = 29f)
        )
        assertTrue(IotDomainLogic.isSnapshotNewerOrChanged(telemetryOnly, live))
        val mergedTelemetry = IotDomainLogic.reconcileLiveSnapshot(telemetryOnly, live)
        assertEquals(live.status, mergedTelemetry.status)
        assertEquals(telemetryOnly.telemetry, mergedTelemetry.telemetry)

        val statusOnly = live.copy(status = live.status.copy(lastSeenAt = now + 2_000, pumpState = "ON"))
        assertTrue(IotDomainLogic.isSnapshotNewerOrChanged(statusOnly, mergedTelemetry))
        val mergedStatus = IotDomainLogic.reconcileLiveSnapshot(statusOnly, mergedTelemetry)
        assertEquals(statusOnly.status, mergedStatus.status)
        assertEquals(telemetryOnly.telemetry, mergedStatus.telemetry)
    }

    @Test fun onlyFreshNewBootStatusCanReleaseAWateringRequestEarly() {
        val submitted = now - 4_000L
        val existing = ready()
        val newBoot = existing.copy(status = existing.status.copy(bootId = "boot-b", ready = false))
        assertTrue(IotDomainLogic.hasNewBootForWaterRequest(newBoot, "boot-a", submitted, now))
        assertFalse(IotDomainLogic.hasNewBootForWaterRequest(newBoot, null, submitted, now))
        assertFalse(IotDomainLogic.hasNewBootForWaterRequest(existing, "boot-a", submitted, now))
        assertFalse(IotDomainLogic.hasNewBootForWaterRequest(newBoot.copy(isFromLocalCache = true), "boot-a", submitted, now))

        val beforeRequest = newBoot.copy(status = newBoot.status.copy(lastSeenAt = submitted - 1))
        assertFalse(IotDomainLogic.hasNewBootForWaterRequest(beforeRequest, "boot-a", submitted, now))
        assertFalse(IotDomainLogic.hasNewBootForWaterRequest(newBoot, "boot-a", submitted, now + 11_000L))

        val readyAgain = newBoot.copy(status = newBoot.status.copy(ready = true))
        assertNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, readyAgain, "tomato"))
        assertNotNull(IotDomainLogic.manualWaterLockReason(DeviceRole.OWNER, newBoot, "tomato"))
    }

    @Test fun missingAcknowledgmentCanRecoverOnlyAfterFreshSafeOffEvidence() {
        val submitted = now - 35_000
        assertTrue(IotDomainLogic.canReleaseUnconfirmedCommand(ready(), "unknown", submitted))
        for (snapshot in listOf(ready().copy(isFromLocalCache = true),
            ready().copy(status = ready().status.copy(pumpState = "ON")),
            ready().copy(status = ready().status.copy(activeCommandId = "unknown")),
            ready().copy(status = ready().status.copy(online = false)))) {
            assertFalse(IotDomainLogic.canReleaseUnconfirmedCommand(snapshot, "unknown", submitted))
        }
        assertFalse(IotDomainLogic.canReleaseUnconfirmedCommand(ready(), "unknown", now - 10_000))
    }

    @Test fun completionEvidenceUpdatesWateringBeforeTheNextTelemetryUpload() {
        val pumping = ready().copy(status = ready().status.copy(pumpState = "ON",
            activeValve = "tomato", activeCommandId = "current"))
        assertTrue(IotDomainLogic.isHardwareWateringZone(pumping, "tomato"))
        val completed = pumping.copy(commandResults = mapOf("current" to
            CommandResult("current", "COMPLETED", "Pump and valve off", now + 1000)))
        assertFalse(IotDomainLogic.isHardwareWateringZone(completed, "tomato"))
        // A snapshot captured before shutdown may finish uploading after its terminal report.
        val latePumpUpload = completed.copy(status = completed.status.copy(lastSeenAt = now + 2000))
        assertFalse(IotDomainLogic.isHardwareWateringZone(latePumpUpload, "tomato"))
        assertFalse(IotDomainLogic.isHardwareWateringZone(pumping.copy(isFromLocalCache = true), "tomato"))
        assertFalse(IotDomainLogic.isHardwareWateringZone(pumping.copy(status = pumping.status.copy(online = false)), "tomato"))
        val unrelated = pumping.copy(commandResults = mapOf("previous" to
            CommandResult("previous", "COMPLETED", "Previous cycle", now + 1000)))
        assertTrue(IotDomainLogic.isHardwareWateringZone(unrelated, "tomato"))
    }

    @Test fun distinctConfirmedCyclesNotifyWithoutAdvisoryCooldown() {
        for (type in listOf("IRRIGATION_STARTED", "IRRIGATION_COMPLETED")) {
            val event = DeviceEvent(eventId = "cycle-2-$type", type = type, severity = "info",
                title = "Irrigation", message = "Hardware confirmed", createdAt = now)
            assertTrue(IotDomainLogic.shouldDispatchDeviceEventNotification(event, now, false, now - 1000))
            assertFalse(IotDomainLogic.shouldDispatchDeviceEventNotification(event, now, true, now - 1000))
        }
    }
}
