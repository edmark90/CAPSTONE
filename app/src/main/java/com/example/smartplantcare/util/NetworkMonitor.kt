package com.example.smartplantcare.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.example.smartplantcare.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tracks validated phone connectivity. IoT warnings use existing request/heartbeat
 * measurements; legacy action-triggered probes remain available for other screens.
 * Toasts are foreground-only, while each screen keeps its existing offline feedback.
 */
object NetworkMonitor {

    /** A latency probe that takes >= this long is considered unstable/slow. */
    private const val SLOW_THRESHOLD_MS = 3000L

    /** Max time we wait for the latency probe. */
    private const val PROBE_TIMEOUT_MS  = 6000L

    /** Reuse a probe result for this long to avoid pinging on every action. */
    private const val CACHE_TTL_MS      = 15000L

    /** Minimum gap between toasts to avoid spamming. */
    private const val TOAST_COOLDOWN_MS = 10000L

    private var appContext: Context? = null
    @Volatile private var lastProbeAt = 0L
    @Volatile private var lastSlow    = false
    @Volatile private var lastToastAt = 0L
    private val probeInFlight = AtomicBoolean(false)
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val syncLock = Any()
    private val deviceHealth = DeviceSyncHealth()
    private var syncGeneration = 0L
    private var warningDeviceId: String? = null
    private var foreground = false
    private var currentNetwork: Network? = null
    private var connectionToast: Toast? = null // Main-thread access only; application context.

    private val _isOnlineFlow = MutableStateFlow(true)
    val isOnlineFlow: StateFlow<Boolean> = _isOnlineFlow.asStateFlow()

    /**
     * Timestamp (epoch ms) when the phone last transitioned from online -> offline.
     * Null while the phone has internet. Used to freeze ESP32 freshness evaluation so
     * an online ESP32 is NOT falsely marked "ESP32 Offline" while the phone has no internet.
     */
    private val _disconnectedAtMsFlow = MutableStateFlow<Long?>(null)
    val disconnectedAtMsFlow: StateFlow<Long?> = _disconnectedAtMsFlow.asStateFlow()

    private var isCallbackRegistered = false

    fun init(context: Context) {
        appContext = context.applicationContext
        val onlineNow = isOnline()
        _isOnlineFlow.value = onlineNow
        _disconnectedAtMsFlow.value = if (onlineNow) null else System.currentTimeMillis()
        registerNetworkCallback()
    }

    private fun setOnlineState(online: Boolean) {
        val wasOnline = _isOnlineFlow.value
        if (wasOnline != online) resetConnectionSamples()
        if (online) {
            _disconnectedAtMsFlow.value = null
        } else if (wasOnline || _disconnectedAtMsFlow.value == null) {
            _disconnectedAtMsFlow.value = System.currentTimeMillis()
        }
        _isOnlineFlow.value = online
    }

    /** Re-checks active network capabilities and updates [isOnlineFlow] immediately. */
    fun refreshOnlineState(): Boolean {
        val onlineNow = isOnline()
        setOnlineState(onlineNow)
        return onlineNow
    }

    private fun registerNetworkCallback() {
        if (isCallbackRegistered) return
        val ctx = appContext ?: return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (currentNetwork != network) {
                        currentNetwork = network
                        resetConnectionSamples()
                    }
                    setOnlineState(isOnline())
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    setOnlineState(hasInternet)
                }

                override fun onLost(network: Network) {
                    // On Android, cm.activeNetwork can still briefly return the lost network inside onLost().
                    val active = try { cm.activeNetwork } catch (_: Throwable) { null }
                    if (active == null || active == network) {
                        setOnlineState(false)
                    } else {
                        setOnlineState(isOnline())
                    }
                }

                override fun onUnavailable() {
                    setOnlineState(false)
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            isCallbackRegistered = true
        } catch (_: Throwable) {
            setOnlineState(isOnline())
        }
    }

    fun setAppForeground(active: Boolean) {
        synchronized(syncLock) {
            if (foreground == active) return
            foreground = active
            deviceHealth.reset(SystemClock.elapsedRealtime())
            syncGeneration++
        }
        if (!active) mainHandler.post { connectionToast?.cancel() }
    }

    fun setActiveDevice(deviceId: String?) {
        synchronized(syncLock) {
            if (warningDeviceId == deviceId) return
            warningDeviceId = deviceId
            deviceHealth.reset(SystemClock.elapsedRealtime())
            syncGeneration++
        }
        mainHandler.post { connectionToast?.cancel() }
    }

    private fun resetConnectionSamples() {
        synchronized(syncLock) {
            deviceHealth.reset(SystemClock.elapsedRealtime())
            syncGeneration++
            lastProbeAt = 0L
            lastSlow = false
        }
        mainHandler.post { connectionToast?.cancel() }
    }

    /** Capture before a request; a result from a previous device/network/foreground session is ignored. */
    fun deviceSyncSession(deviceId: String): Long? = synchronized(syncLock) {
        syncGeneration.takeIf { foreground && warningDeviceId == deviceId && _isOnlineFlow.value }
    }

    fun recordDeviceRequest(deviceId: String, session: Long?, durationMs: Long, code: Int?, networkFailure: Boolean) {
        synchronized(syncLock) {
            if (session == null || session != syncGeneration || !foreground ||
                warningDeviceId != deviceId || !_isOnlineFlow.value) return
            deviceHealth.recordRequest(SystemClock.elapsedRealtime(), durationMs,
                successful = code != null && code in 200..299, networkFailure = networkFailure)
        }
    }

    fun recordDeviceHeartbeat(deviceId: String, stamp: Long, ageMs: Long, fromRealtime: Boolean) {
        synchronized(syncLock) {
            if (!foreground || warningDeviceId != deviceId || !_isOnlineFlow.value) return
            deviceHealth.recordHeartbeat(SystemClock.elapsedRealtime(), stamp, ageMs, fromRealtime)
        }
    }

    fun notifyIfDeviceSyncUnstable(deviceId: String, importantFeedbackActive: Boolean) {
        val ctx = appContext ?: return
        val session: Long
        val warning: DeviceSyncWarning
        synchronized(syncLock) {
            session = syncGeneration
            warning = deviceHealth.takeWarning(SystemClock.elapsedRealtime(), allowed = foreground &&
                warningDeviceId == deviceId && _isOnlineFlow.value && !importantFeedbackActive) ?: return
        }
        mainHandler.post {
            val stillCurrent = synchronized(syncLock) {
                session == syncGeneration && foreground && warningDeviceId == deviceId &&
                    deviceHealth.currentWarning(SystemClock.elapsedRealtime()) == warning &&
                    (lastToastAt == 0L || SystemClock.elapsedRealtime() - lastToastAt >= 60_000L)
            }
            if (stillCurrent && isOnline()) {
                val message = when (warning) {
                    DeviceSyncWarning.NETWORK_UNSTABLE -> R.string.device_network_unstable
                    DeviceSyncWarning.DEVICE_UPDATES_DELAYED -> R.string.device_updates_delayed
                }
                connectionToast?.cancel()
                lastToastAt = SystemClock.elapsedRealtime()
                connectionToast = Toast.makeText(ctx, message, Toast.LENGTH_SHORT).also { it.show() }
            }
        }
    }

    /** True only when the device has a validated internet connection. */
    fun isOnline(): Boolean {
        return try {
            val ctx = appContext ?: return false
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Non-blocking check: if the device IS online but the connection is slow/unstable,
     * shows an "Unstable connection" toast asynchronously without delaying caller workflows.
     */
    fun notifyIfUnstable() {
        val ctx = appContext ?: return
        if (!isOnline()) return
        val generation = synchronized(syncLock) { syncGeneration }

        val now = SystemClock.elapsedRealtime()
        val useCache = lastProbeAt != 0L && (now - lastProbeAt) < CACHE_TTL_MS
        if (useCache) {
            if (lastSlow) showUnstableToast(ctx, generation)
            return
        }
        if (!probeInFlight.compareAndSet(false, true)) return

        monitorScope.launch {
            try {
                val slow = probeLatency()
                synchronized(syncLock) {
                    if (generation != syncGeneration) return@launch
                    lastSlow = slow
                    lastProbeAt = SystemClock.elapsedRealtime()
                }
                if (slow && isOnline()) {
                    showUnstableToast(ctx, generation)
                }
            } finally {
                probeInFlight.set(false)
            }
        }
    }

    /** Latency probe against a lightweight connectivity-check endpoint. */
    private suspend fun probeLatency(): Boolean {
        return try {
            val start = SystemClock.elapsedRealtime()
            val probeResult = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                val url = URL("https://connectivitycheck.gstatic.com/generate_204")
                val conn = url.openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "GET"
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            // Treat timeout (null) or non-2xx or slow response as unstable
            probeResult != true || elapsed >= SLOW_THRESHOLD_MS
        } catch (e: Exception) {
            true // probe itself failed -> likely unstable
        }
    }

    private fun showUnstableToast(context: Context, generation: Long) {
        mainHandler.post {
            val allowed = synchronized(syncLock) {
                val cooldown = if (warningDeviceId != null) 60_000L else TOAST_COOLDOWN_MS
                foreground && generation == syncGeneration &&
                    (lastToastAt == 0L || SystemClock.elapsedRealtime() - lastToastAt >= cooldown)
            }
            if (allowed && isOnline()) {
                lastToastAt = SystemClock.elapsedRealtime()
                connectionToast?.cancel()
                connectionToast = Toast.makeText(context, R.string.unstable_connection, Toast.LENGTH_SHORT).also { it.show() }
            }
        }
    }
}
