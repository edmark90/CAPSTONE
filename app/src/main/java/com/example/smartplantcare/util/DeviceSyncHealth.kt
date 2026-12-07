package com.example.smartplantcare.util

internal enum class DeviceSyncWarning { NETWORK_UNSTABLE, DEVICE_UPDATES_DELAYED }

/** Bounded, monotonic warning policy. Its caller serializes access and supplies existing sync results. */
internal class DeviceSyncHealth {
    private var startedAtMs = 0L
    private var slowCount = 0
    private var failureCount = 0
    private var fastCount = 0
    private var unstable = false
    private var lastFastCloudAtMs: Long? = null
    private var heartbeatAtMs: Long? = null
    private var lastHeartbeatStamp = 0L
    private var lastWarningAtMs: Long? = null

    fun reset(nowMs: Long) {
        startedAtMs = nowMs
        slowCount = 0
        failureCount = 0
        fastCount = 0
        unstable = false
        lastFastCloudAtMs = null
        heartbeatAtMs = null
        lastHeartbeatStamp = 0L
        // Keep the toast cooldown across foreground, device and network changes.
    }

    fun recordRequest(nowMs: Long, durationMs: Long, successful: Boolean, networkFailure: Boolean) {
        when {
            successful && durationMs >= 3000L -> {
                slowCount = (slowCount + 1).coerceAtMost(2)
                failureCount = 0
                fastCount = 0
                if (slowCount == 2) unstable = true
            }
            successful -> {
                slowCount = 0
                failureCount = 0
                fastCount = if (durationMs in 0..1500L) (fastCount + 1).coerceAtMost(2) else 0
                if (fastCount > 0) lastFastCloudAtMs = nowMs
                if (fastCount == 2) unstable = false
            }
            networkFailure -> {
                failureCount = (failureCount + 1).coerceAtMost(2)
                slowCount = 0
                fastCount = 0
                if (failureCount == 2) unstable = true
            }
            else -> { // HTTP auth, permission and application errors are not connectivity evidence.
                slowCount = 0
                failureCount = 0
                fastCount = 0
            }
        }
    }

    fun recordHeartbeat(nowMs: Long, stamp: Long, ageMs: Long, fromRealtime: Boolean) {
        if (stamp <= 0 || stamp < lastHeartbeatStamp) return
        heartbeatAtMs = nowMs - ageMs.coerceAtLeast(0)
        if (fromRealtime && stamp > lastHeartbeatStamp && ageMs in 0..1500L) {
            // Distinct fresh server heartbeats also prove recovery without extra REST probes.
            recordRequest(nowMs, ageMs, successful = true, networkFailure = false)
        }
        lastHeartbeatStamp = stamp
    }

    fun currentWarning(nowMs: Long): DeviceSyncWarning? = when {
        nowMs - startedAtMs < 10_000L -> null // Allow initial TLS/socket startup to settle.
        unstable -> DeviceSyncWarning.NETWORK_UNSTABLE
        fastCount == 2 && lastFastCloudAtMs?.let { nowMs - it in 0..20_000L } == true &&
            heartbeatAtMs?.let { nowMs - it >= 12_000L } == true -> DeviceSyncWarning.DEVICE_UPDATES_DELAYED
        else -> null
    }

    fun takeWarning(nowMs: Long, allowed: Boolean): DeviceSyncWarning? {
        if (!allowed) return null
        val warning = currentWarning(nowMs) ?: return null
        if (lastWarningAtMs?.let { nowMs - it < 60_000L } == true) return null
        lastWarningAtMs = nowMs
        return warning
    }
}
