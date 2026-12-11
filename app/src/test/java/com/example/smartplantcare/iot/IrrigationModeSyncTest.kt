package com.example.smartplantcare.iot

import org.junit.Assert.*
import org.junit.Test

class IrrigationModeSyncTest {
    private fun snapshot() = LiveDeviceSnapshot(
        deviceId = "box",
        status = DeviceStatus(online = true, lastSeenAt = IotDomainLogic.estimatedServerNowMs(),
            autoIrrigationEnabled = true, autoIrrigationRequestId = "old"),
        config = DeviceConfig(autoIrrigationEnabled = false, autoIrrigationRequestId = "manual")
    )

    @Test fun cloudWriteAloneCannotConfirmManualMode() {
        val snap = snapshot()
        assertTrue(IrrigationModeSync.isPending(snap))
        assertFalse(IrrigationModeSync.isConfirmed(snap, "manual", false))
        assertFalse(IrrigationModeSync.isConfirmed(snap.copy(status = snap.status.copy(
            autoIrrigationEnabled = false)), "manual", false))
    }

    @Test fun requiresMatchingFreshDeviceAcknowledgment() {
        val snap = snapshot().let { it.copy(status = it.status.copy(
            autoIrrigationEnabled = false, autoIrrigationRequestId = "manual")) }
        assertFalse(IrrigationModeSync.isPending(snap))
        assertTrue(IrrigationModeSync.isConfirmed(snap, "manual", false))
        assertFalse(IrrigationModeSync.isConfirmed(snap, "another-request", false))
        assertFalse(IrrigationModeSync.isConfirmed(snap, "manual", true))
        assertFalse(IrrigationModeSync.isConfirmed(snap.copy(isFromLocalCache = true), "manual", false))
        assertFalse(IrrigationModeSync.isConfirmed(snap.copy(status = snap.status.copy(
            online = false)), "manual", false))
        assertFalse(IrrigationModeSync.isConfirmed(snap.copy(status = snap.status.copy(
            lastSeenAt = 1L)), "manual", false))
    }
}
