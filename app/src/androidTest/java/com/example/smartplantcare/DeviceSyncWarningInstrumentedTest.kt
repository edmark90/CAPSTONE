package com.example.smartplantcare

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.iot.IotFirebaseRepository
import com.example.smartplantcare.iot.DeviceStatus
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.util.DeviceSyncHealth
import com.example.smartplantcare.util.DeviceSyncWarning
import com.example.smartplantcare.util.NetworkMonitor
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Real repository/monitor/Toast path with intercepted requests: no real Firebase data access. */
@RunWith(AndroidJUnit4::class)
class DeviceSyncWarningInstrumentedTest {
    @Test
    fun telemetryReachesTheAppWhileStatusRequestIsStalled() = runBlocking {
        val device = "live-readings-test"
        val sampleAt = System.currentTimeMillis()
        val releaseStatus = CountDownLatch(1)
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            val request = chain.request()
            when (request.url.encodedPath) {
                "/devices/$device/status.json" -> {
                    assertTrue("Telemetry must arrive before the status request is released",
                        releaseStatus.await(3, TimeUnit.SECONDS))
                    throw SocketTimeoutException("Simulated stalled status request")
                }
                "/devices/$device/telemetry.json" -> Response.Builder().request(request)
                    .protocol(Protocol.HTTP_1_1).code(200).message("Local test")
                    .body("""{"updatedAt":$sampleAt,"dhtValid":true,"temperatureC":29.5}""".toResponseBody())
                    .build()
                else -> error("Unexpected full device request")
            }
        }.build()
        val repository = IotFirebaseRepository()
        IotFirebaseRepository::class.java.getDeclaredField("restClient").apply { isAccessible = true }
            .set(repository, client)
        val existing = LiveDeviceSnapshot(device, status = DeviceStatus(online = true, lastSeenAt = sampleAt - 3_000))
        var updates = 0
        repository.fetchLiveReadingsViaRest(existing).collect { snapshot ->
            try {
                assertEquals(existing.status, snapshot.status)
                assertEquals(sampleAt, snapshot.telemetry.updatedAt)
                assertEquals(29.5f, snapshot.telemetry.temperatureC!!, 0.01f)
                updates++
            } finally {
                releaseStatus.countDown()
            }
        }
        assertEquals(1, updates)
        assertEquals(2, calls.get())
    }

    @Test
    fun requestMeasurementsToastRecoveryAndSessionIsolation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        FirebaseDatabase.getInstance("https://smartplantcare-7c3e5-default-rtdb.asia-southeast1.firebasedatabase.app").goOffline()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val online = runBlocking {
                withTimeoutOrNull(15_000) {
                    while (!NetworkMonitor.refreshOnlineState()) delay(100)
                    true
                } == true
            }
            assumeTrue("Requires a validated emulator network; HTTP requests below are intercepted locally", online)
            instrumentation.waitForIdleSync()
            val device = "sync-warning-test"
            NetworkMonitor.setActiveDevice(device)
            val health = NetworkMonitor::class.java.getDeclaredField("deviceHealth").apply { isAccessible = true }
                .get(NetworkMonitor) as DeviceSyncHealth
            val lock = NetworkMonitor::class.java.getDeclaredField("syncLock").apply { isAccessible = true }.get(NetworkMonitor)
            val toastAt = NetworkMonitor::class.java.getDeclaredField("lastToastAt").apply { isAccessible = true }
            fun resetWarm() = synchronized(lock) { health.reset(SystemClock.elapsedRealtime() - 10_000) }
            fun warning() = synchronized(lock) { health.currentWarning(SystemClock.elapsedRealtime()) }
            val calls = AtomicInteger()
            val mode = AtomicInteger(0) // 0=slow success, 1=permission error, 2=timeout, 3=fast success
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls.incrementAndGet()
                if (mode.get() == 0) Thread.sleep(3100)
                if (mode.get() == 2) throw SocketTimeoutException("Simulated transport timeout")
                val body = when {
                    chain.request().url.encodedPath.endsWith("/status.json") -> "{\"online\":true}"
                    chain.request().url.encodedPath.endsWith("/telemetry.json") -> "{}"
                    else -> "{\"status\":{\"online\":true},\"telemetry\":{}}"
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(if (mode.get() == 1) 403 else 200).message("Local test")
                    .body(body.toResponseBody()).build()
            }.build()
            val repository = IotFirebaseRepository()
            IotFirebaseRepository::class.java.getDeclaredField("restClient").apply { isAccessible = true }.set(repository, client)
            fun read() = runBlocking { repository.fetchDeviceSnapshotViaRest(device) }
            try {
                resetWarm()
                toastAt.setLong(NetworkMonitor, 0L)
                assertTrue(read().isSuccess)
                assertNull(warning())
                assertTrue(read().isSuccess)
                assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, warning())
                assertEquals("Warning collection must not issue its own probe", 2, calls.get())
                instrumentation.runOnMainSync { NetworkMonitor.notifyIfDeviceSyncUnstable(device, importantFeedbackActive = true) }
                assertEquals(0L, toastAt.getLong(NetworkMonitor))
                val text = context.getString(R.string.device_network_unstable)
                val event = instrumentation.uiAutomation.executeAndWaitForEvent(
                    { instrumentation.runOnMainSync { NetworkMonitor.notifyIfDeviceSyncUnstable(device, false) } },
                    { it.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && it.text.any { part -> part.toString().contains(text) } },
                    5000
                )
                event.recycle()
                val firstToastAt = toastAt.getLong(NetworkMonitor)
                assertTrue(firstToastAt > 0)
                instrumentation.runOnMainSync { NetworkMonitor.notifyIfDeviceSyncUnstable(device, false) }
                instrumentation.waitForIdleSync()
                assertEquals(firstToastAt, toastAt.getLong(NetworkMonitor))

                resetWarm(); mode.set(1)
                assertTrue(read().isFailure); assertTrue(read().isFailure)
                assertNull("HTTP permission errors must not be called unstable internet", warning())
                mode.set(2)
                assertTrue(read().isFailure); assertTrue(read().isFailure)
                assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, warning())
                mode.set(3)
                assertTrue(read().isSuccess)
                assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, warning())
                assertTrue(read().isSuccess)
                assertNull(warning())

                NetworkMonitor.recordDeviceHeartbeat(device, 1_800_000_000_000, 20_000, false)
                assertEquals(DeviceSyncWarning.DEVICE_UPDATES_DELAYED, warning())
                NetworkMonitor.recordDeviceHeartbeat(device, 1_800_000_000_001, 0, true)
                assertNull(warning())

                resetWarm(); mode.set(0)
                val existing = LiveDeviceSnapshot(device, isFromLocalCache = false)
                fun heartbeatRead() = runBlocking {
                    repository.fetchDeviceSnapshotViaRest(device, existingSnapshot = existing, heartbeatOnly = true)
                }
                assertTrue(heartbeatRead().isSuccess)
                assertNull("Parallel telemetry reads must not count as another slow sync sample", warning())
                assertTrue(heartbeatRead().isSuccess)
                assertEquals(DeviceSyncWarning.NETWORK_UNSTABLE, warning())

                instrumentation.uiAutomation.executeShellCommand("svc wifi disable").close()
                instrumentation.uiAutomation.executeShellCommand("svc data disable").close()
                assertTrue(runBlocking {
                    withTimeoutOrNull(10_000) {
                        while (NetworkMonitor.refreshOnlineState()) delay(100)
                        true
                    } == true
                })
                assertNull(NetworkMonitor.deviceSyncSession(device))
                assertNotNull(NetworkMonitor.disconnectedAtMsFlow.value)
                resetWarm()
                mode.set(2); read(); read()
                assertNull(warning())
                instrumentation.runOnMainSync { NetworkMonitor.notifyIfDeviceSyncUnstable(device, false) }
                instrumentation.waitForIdleSync()
                assertEquals("Offline must not create an unstable toast", firstToastAt, toastAt.getLong(NetworkMonitor))
                instrumentation.uiAutomation.executeShellCommand("svc wifi enable").close()
                instrumentation.uiAutomation.executeShellCommand("svc data enable").close()
                assertTrue(runBlocking {
                    withTimeoutOrNull(15_000) {
                        while (!NetworkMonitor.refreshOnlineState()) delay(100)
                        true
                    } == true
                })
                assertNull(NetworkMonitor.disconnectedAtMsFlow.value)

                val oldSession = NetworkMonitor.deviceSyncSession(device)
                assertNotNull(oldSession)
                scenario.moveToState(Lifecycle.State.CREATED)
                assertNull(NetworkMonitor.deviceSyncSession(device))
                scenario.moveToState(Lifecycle.State.RESUMED)
                resetWarm()
                NetworkMonitor.recordDeviceRequest(device, oldSession, 6000, null, true)
                NetworkMonitor.recordDeviceRequest(device, oldSession, 6000, null, true)
                assertNull("Late background-session results must be discarded", warning())
                val resumedSession = NetworkMonitor.deviceSyncSession(device)
                NetworkMonitor.setActiveDevice("another-device")
                resetWarm()
                NetworkMonitor.recordDeviceRequest(device, resumedSession, 6000, null, true)
                NetworkMonitor.recordDeviceRequest(device, resumedSession, 6000, null, true)
                assertNull(warning())
                assertEquals(14, calls.get())
                android.util.Log.i("DeviceSyncWarningTest", "PASS: actual Toast, recovery, permission errors, heartbeat route, offline/reconnect, old sessions; exactly 14 intercepted requests")
            } finally {
                instrumentation.uiAutomation.executeShellCommand("svc wifi enable").close()
                instrumentation.uiAutomation.executeShellCommand("svc data enable").close()
                NetworkMonitor.setActiveDevice(null)
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }
}
