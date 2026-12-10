package com.example.smartplantcare.iot

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Uses the authenticated user's current device links, including revocations, on every run. */
class WeatherRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return Result.success()
        val repository = IotFirebaseRepository()
        val retention = applicationContext.getSharedPreferences("weather-retention", Context.MODE_PRIVATE)
        val links = repository.fetchUserDevicesViaRest(uid).getOrElse { return Result.retry() }
        var failed = false
        for (link in links.filter { it.role.canControl }) {
            try {
                repository.refreshSavedWeather(link.deviceId).getOrThrow()
                if (link.role == DeviceRole.OWNER) {
                    val cutoff = IotDomainLogic.sevenDayCutoffDateKeyPht()
                    val key = "$uid/${link.deviceId}"
                    if (retention.getString(key, null) != cutoff) {
                        repository.pruneExpiredHistoryDays(link.deviceId, cutoff).onSuccess {
                            retention.edit().putString(key, cutoff).apply()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
        return if (failed) Result.retry() else Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WeatherRefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "saved-box-weather", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
