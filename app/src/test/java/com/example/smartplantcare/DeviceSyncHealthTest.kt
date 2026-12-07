package com.example.smartplantcare

import com.example.smartplantcare.util.DeviceSyncHealth
import com.example.smartplantcare.util.DeviceSyncWarning
import org.junit.Assert.*
import org.junit.Test

class DeviceSyncHealthTest {
    private fun health() = DeviceSyncHealth().apply { reset(0) }
    private fun DeviceSyncHealth.success(now: Long, duration: Long) = recordRequest(now, duration, true, false)
    private fun DeviceSyncHealth.failure(now: Long) = recordRequest(now, 6000, false, true)

    @Test fun repeatedSlowRequestsWarnOncePerMinute() {
        val health = health()
        health.success(11_000, 3000)
        assertNull(health.takeWarning(11_000, true))
        health.success(12_000, 3000)
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.takeWarning(12_000, true))
        assertNull(health.takeWarning(71_999, true))
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.takeWarning(72_000, true))
    }

    @Test fun startupAndSingleSpikesDoNotWarn() {
        val health = health()
        health.success(1, 3000); health.success(2, 3000)
        assertNull(health.currentWarning(9999))
        health.success(10_000, 1000); health.success(11_000, 1000)
        assertNull(health.currentWarning(11_000))
        health.success(12_000, 4000); health.success(13_000, 2999); health.success(14_000, 4000)
        assertNull(health.currentWarning(14_000))
    }

    @Test fun transportFailuresCountButHttpRejectionsDoNot() {
        val health = health()
        health.failure(11_000)
        health.recordRequest(12_000, 6000, successful = false, networkFailure = false)
        health.failure(13_000)
        assertNull(health.currentWarning(13_000))
        health.failure(14_000)
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.currentWarning(14_000))
        health.reset(14_000)
        repeat(5) { health.recordRequest(25_000 + it.toLong(), 6000, false, false) }
        assertNull(health.currentWarning(26_000))
    }

    @Test fun recoveryRequiresTwoFastResults() {
        val health = health()
        health.failure(11_000); health.failure(12_000)
        health.success(13_000, 1500)
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.currentWarning(13_000))
        health.success(14_000, 1501); health.success(15_000, 1500)
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.currentWarning(15_000))
        health.success(16_000, 1500)
        assertNull(health.currentWarning(16_000))
    }

    @Test fun freshRealtimeHeartbeatsRecoverWithoutExtraRestRequests() {
        val health = health()
        health.failure(11_000); health.failure(12_000)
        health.recordHeartbeat(13_000, 100, 50, true)
        health.recordHeartbeat(14_000, 100, 1050, true) // Same server update cannot count twice.
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.currentWarning(14_000))
        health.recordHeartbeat(15_000, 101, 50, true)
        assertNull(health.currentWarning(15_000))
    }

    @Test fun slowCloudAndStaleHeartbeatAreDifferentWarnings() {
        val health = health()
        health.success(11_000, 200); health.success(12_000, 200)
        health.recordHeartbeat(12_000, 100, 12_000, false)
        assertEquals(DeviceSyncWarning.DEVICE_UPDATES_DELAYED, health.currentWarning(12_000))
        health.success(13_000, 3000); health.success(14_000, 3000)
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.currentWarning(14_000))
    }

    @Test fun noEsp32BlameWithoutRecentFastCloudEvidence() {
        val health = health()
        health.recordHeartbeat(11_000, 100, 20_000, false)
        assertNull(health.currentWarning(11_000))
        health.success(12_000, 100); health.success(13_000, 100)
        assertEquals(DeviceSyncWarning.DEVICE_UPDATES_DELAYED, health.currentWarning(13_000))
        assertNull(health.currentWarning(33_001))
    }

    @Test fun freshAndRegressiveHeartbeatsAreHandledMonotonically() {
        val health = health()
        health.success(11_000, 100); health.success(12_000, 100)
        health.recordHeartbeat(12_000, 200, 0, false)
        health.recordHeartbeat(12_001, 100, 90_000, false)
        assertNull(health.currentWarning(12_001))
        assertEquals(DeviceSyncWarning.DEVICE_UPDATES_DELAYED, health.currentWarning(24_000))
        health.recordHeartbeat(24_001, 300, 0, true)
        assertNull(health.currentWarning(24_001))
    }

    @Test fun importantFeedbackAndBackgroundDoNotConsumeWarningCooldown() {
        val health = health()
        health.failure(11_000); health.failure(12_000)
        assertNull(health.takeWarning(12_000, allowed = false))
        assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, health.takeWarning(12_001, allowed = true))
    }

    @Test fun networkOrDeviceResetDropsSamplesButKeepsAntiSpamCooldown() {
        val health = health()
        health.failure(11_000); health.failure(12_000)
        assertNotNull(health.takeWarning(12_000, true))
        health.reset(13_000)
        assertNull(health.currentWarning(24_000))
        health.failure(25_000); health.failure(26_000)
        assertNull(health.takeWarning(26_000, true))
        assertNotNull(health.takeWarning(72_000, true))
    }
}
