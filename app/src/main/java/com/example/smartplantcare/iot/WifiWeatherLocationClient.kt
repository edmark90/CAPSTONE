package com.example.smartplantcare.iot

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class WifiWeatherSnapshot(
    val locationName: String,
    val lat: Double,
    val lon: Double,
    val rainProbabilityPct: Int,
    val provider: String = "open-meteo-gps",
    val locationSource: String = "owner_gps",
    val fetchedAt: Long = IotDomainLogic.estimatedServerNowMs()
)

data class CapturedGpsCoordinates(
    val lat: Double,
    val lon: Double,
    val locationName: String? = null
)

class LocationPermissionMissingException(
    message: String = "Location permission is required to detect the plant box GPS location."
) : SecurityException(message)

class LocationServiceDisabledException(
    message: String = "Phone Location (GPS) is turned OFF. Turn on Location to detect your plant box's new weather location."
) : IllegalStateException(message)

/**
 * Resolves the Plant Box's accurate installation location from the OWNER's Android phone GPS
 * (using built-in Android LocationManager + Geocoder, with zero Play Services dependency),
 * and fetches the live 3-hour rain probability % from Open-Meteo.
 *
 * Shared users (OPERATOR / VIEWER) NEVER call [fetchOwnerMobileGpsAndRainForecast]; they use
 * [fetchRainForecastForCoordinates] with the Owner's already-saved box coordinates in Firebase.
 * Once saved during initial setup, the Owner's Dashboard also uses [fetchRainForecastForCoordinates]
 * so phone Location (GPS) can stay OFF unless the Owner explicitly taps "Change Location" in Settings.
 */
class WifiWeatherLocationClient {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun isLocationServiceEnabled(context: Context): Boolean {
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(false)
    }

    /**
     * Captures the phone's GPS/Network coordinates (offline-safe, works even while connected to
     * ESP32 SoftAP during initial provisioning). Optionally attempts reverse-geocoding if
     * [resolvePlaceName] is true and internet is available.
     */
    suspend fun capturePhoneGpsCoordinates(
        context: Context,
        requireLocationServiceOn: Boolean = true,
        resolvePlaceName: Boolean = false
    ): Result<CapturedGpsCoordinates> = withContext(Dispatchers.IO) {
        runCatching {
            if (!hasLocationPermission(context)) {
                throw LocationPermissionMissingException()
            }
            if (requireLocationServiceOn && !isLocationServiceEnabled(context)) {
                throw LocationServiceDisabledException()
            }
            val location = resolveCurrentOrLastLocation(
                context = context,
                preferFresh = requireLocationServiceOn
            ) ?: throw IllegalStateException("Could not get GPS fix. Move near a window or try again.")

            val lat = location.latitude
            val lon = location.longitude
            val name = if (resolvePlaceName) {
                runCatching { reverseGeocodeName(context, lat, lon) }.getOrNull()
            } else {
                null
            }
            CapturedGpsCoordinates(lat = lat, lon = lon, locationName = name)
        }
    }

    /**
     * Turns previously captured setup coordinates into a full [WifiWeatherSnapshot] once phone
     * internet is available (resolving city/province name + Open-Meteo 3-hour rain forecast).
     */
    suspend fun resolveWeatherForCapturedCoordinates(
        context: Context,
        coords: CapturedGpsCoordinates
    ): Result<WifiWeatherSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val placeName = coords.locationName
                ?.takeIf { it.isNotBlank() }
                ?: reverseGeocodeName(context, coords.lat, coords.lon)
            val (rainPct, provider) = fetch3hMaxRainForecast(coords.lat, coords.lon)
                ?: throw IllegalStateException("Weather API unavailable right now. Check internet and retry.")
            WifiWeatherSnapshot(
                locationName = placeName,
                lat = coords.lat,
                lon = coords.lon,
                rainProbabilityPct = rainPct,
                provider = provider,
                locationSource = "owner_gps"
            )
        }
    }

    /**
     * Resolves a human-readable "City, Province" label for [lat]/[lon] without needing GPS to be ON.
     */
    suspend fun resolvePlaceNameForCoordinates(
        context: Context,
        lat: Double,
        lon: Double
    ): String = withContext(Dispatchers.IO) {
        reverseGeocodeName(context, lat, lon)
    }

    /**
     * OWNER-ONLY: Captures the phone's real GPS/Network location (requiring phone Location ON),
     * reverse-geocodes it to a clean "City, Province" label, and fetches Open-Meteo 3-hour max
     * precipitation probability.
     */
    suspend fun fetchOwnerMobileGpsAndRainForecast(context: Context): Result<WifiWeatherSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!hasLocationPermission(context)) {
                    throw LocationPermissionMissingException()
                }
                if (!isLocationServiceEnabled(context)) {
                    throw LocationServiceDisabledException()
                }

                val location = resolveCurrentOrLastLocation(context, preferFresh = true)
                    ?: throw IllegalStateException("Could not get GPS fix yet. Keep Location ON and try again.")

                val lat = location.latitude
                val lon = location.longitude
                val placeName = reverseGeocodeName(context, lat, lon)
                val (rainPct, provider) = fetch3hMaxRainForecast(lat, lon)
                    ?: throw IllegalStateException("Weather API unavailable right now. Check internet and retry.")

                WifiWeatherSnapshot(
                    locationName = placeName,
                    lat = lat,
                    lon = lon,
                    rainProbabilityPct = rainPct,
                    provider = provider,
                    locationSource = "owner_gps"
                )
            }
        }

    /**
     * Fetches the live 3-hour rain forecast from Open-Meteo for the box's existing saved coordinates
     * WITHOUT accessing phone GPS or requesting location permission. Safe for shared users.
     */
    suspend fun fetchRainForecastForCoordinates(
        lat: Double,
        lon: Double,
        locationName: String,
        locationSource: String = "owner_gps"
    ): Result<WifiWeatherSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(lat != 0.0 || lon != 0.0) { "Box coordinates have not been set by the Owner yet." }
                val fetchedAt = IotDomainLogic.estimatedServerNowMs()
                val (rainPct, provider) = fetch3hMaxRainForecast(lat, lon)
                    ?: throw IllegalStateException("Weather API unavailable right now. Check internet and retry.")
                val cleanName = locationName.trim().ifBlank {
                    String.format(Locale.US, "%.3f, %.3f", lat, lon)
                }
                WifiWeatherSnapshot(
                    locationName = cleanName,
                    lat = lat,
                    lon = lon,
                    rainProbabilityPct = rainPct,
                    provider = provider,
                    locationSource = locationSource,
                    fetchedAt = fetchedAt
                )
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun resolveCurrentOrLastLocation(
        context: Context,
        preferFresh: Boolean = true
    ): Location? {
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        val providers = buildList {
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                add(0, LocationManager.FUSED_PROVIDER)
            }
        }

        val allCandidates = (providers + listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )).distinct()

        // If quick background capture is acceptable and OS already has a very recent (<2 min) fix, reuse it fast
        if (!preferFresh) {
            val recentKnown = allCandidates
                .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
            if (recentKnown != null && (System.currentTimeMillis() - recentKnown.time) <= 120_000L) {
                return recentKnown
            }
        }

        // 1. Try fresh current location with bounded timeout (prefer FUSED / GPS / NETWORK)
        val timeoutMs = if (preferFresh) 5_500L else 4_000L
        for (provider in providers) {
            val fresh = requestFreshLocation(context, lm, provider, timeoutMs = timeoutMs)
            if (fresh != null) return fresh
        }

        // 2. Fallback to freshest valid lastKnownLocation across all enabled/passive providers
        return allCandidates
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestFreshLocation(
        context: Context,
        lm: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? = withTimeoutOrNull(timeoutMs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    lm.getCurrentLocation(
                        provider,
                        signal,
                        context.mainExecutor
                    ) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } else {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val listener = object : LocationListenerCompat {
                        override fun onLocationChanged(location: Location) {
                            runCatching { lm.removeUpdates(this) }
                            if (cont.isActive) cont.resume(location)
                        }
                    }
                    cont.invokeOnCancellation {
                        runCatching { lm.removeUpdates(listener) }
                    }
                    runCatching {
                        @Suppress("DEPRECATION")
                        lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
    }

    private suspend fun reverseGeocodeName(context: Context, lat: Double, lon: Double): String {
        val fromAndroid = runCatching {
            if (!Geocoder.isPresent()) return@runCatching null
            val geocoder = Geocoder(context, Locale.getDefault())
            val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(4_000L) {
                    suspendCancellableCoroutine { cont ->
                        runCatching {
                            geocoder.getFromLocation(lat, lon, 1) { list ->
                                if (cont.isActive) cont.resume(list.firstOrNull())
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
            }
            if (address != null) {
                formatLocationName(
                    city = address.locality ?: address.subAdminArea ?: "",
                    region = address.adminArea ?: "",
                    countryCode = address.countryCode ?: "",
                    lat = lat,
                    lon = lon
                )
            } else {
                null
            }
        }.getOrNull()

        if (!fromAndroid.isNullOrBlank()) return fromAndroid

        // Lightweight Nominatim fallback if device Geocoder backend is unavailable
        val fromNominatim = runCatching {
            val url = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.5f&lon=%.5f&zoom=10",
                lat,
                lon
            )
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SmartPlantCare-Android/3.1")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val json = JSONObject(resp.body?.string().orEmpty())
                val addr = json.optJSONObject("address") ?: return@runCatching null
                val city = addr.optString("city", "")
                    .ifBlank { addr.optString("town", "") }
                    .ifBlank { addr.optString("municipality", "") }
                    .ifBlank { addr.optString("village", "") }
                val region = addr.optString("state", "")
                    .ifBlank { addr.optString("province", "") }
                val cc = addr.optString("country_code", "").uppercase(Locale.US)
                formatLocationName(city, region, cc, lat, lon)
            }
        }.getOrNull()

        return fromNominatim ?: String.format(Locale.US, "%.3f, %.3f", lat, lon)
    }

    /**
     * Fetches the next-3-hour maximum rain probability (%).
     * 1. Primary: Open-Meteo (`api.open-meteo.com`).
     * 2. Automatic Fallback: MET Norway (`api.met.no`) whenever Open-Meteo is unreachable or
     *    timed out on the user's ISP, keeping weather sync & ESP32 rain integration reliable.
     */
    private fun fetch3hMaxRainForecast(lat: Double, lon: Double): Pair<Int, String>? {
        val openMeteo = fetchOpenMeteo3hMaxRainPct(lat, lon)
        if (openMeteo != null) {
            return openMeteo to "open-meteo-gps"
        }
        val metNo = fetchMetNo3hMaxRainPct(lat, lon)
        if (metNo != null) {
            return metNo to "met-no-fallback"
        }
        return null
    }

    private fun fetchOpenMeteo3hMaxRainPct(lat: Double, lon: Double): Int? {
        return runCatching {
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&hourly=precipitation_probability&forecast_hours=3&timezone=auto",
                lat,
                lon
            )
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SmartPlantCare-Android/3.2")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val json = JSONObject(resp.body?.string().orEmpty())
                val hourly = json.optJSONObject("hourly") ?: return@runCatching null
                val arr = hourly.optJSONArray("precipitation_probability") ?: return@runCatching null
                if (arr.length() == 0) return@runCatching null
                var maxProb = 0
                val count = minOf(3, arr.length())
                for (i in 0 until count) {
                    val p = arr.optInt(i, 0)
                    if (p > maxProb) maxProb = p
                }
                maxProb.coerceIn(0, 100)
            }
        }.getOrNull()
    }

    private fun fetchMetNo3hMaxRainPct(lat: Double, lon: Double): Int? {
        return runCatching {
            val url = String.format(
                Locale.US,
                "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f",
                lat,
                lon
            )
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SmartPlantCare-Android/3.2 (github.com/smartplantcare)")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                parseMetNo3hRainProbabilityPct(resp.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    companion object {
        /**
         * Derives a conservative 0..100% 3-hour rain probability from MET Norway's compact
         * Locationforecast 2.0 JSON (`timeseries[0..2]` `precipitation_amount` + `symbol_code`).
         */
        internal fun parseMetNo3hRainProbabilityPct(jsonBody: String): Int? {
            if (jsonBody.isBlank()) return null
            return runCatching {
                val root = JsonParser.parseString(jsonBody).asJsonObject
                val series = root.getAsJsonObject("properties")
                    ?.getAsJsonArray("timeseries")
                    ?: return@runCatching null
                if (series.size() == 0) return@runCatching null

                var maxProb = 0
                val count = minOf(3, series.size())
                for (i in 0 until count) {
                    val data = series.get(i)?.asJsonObject?.getAsJsonObject("data") ?: continue
                    val next1h = data.getAsJsonObject("next_1_hours")
                    val next6h = data.getAsJsonObject("next_6_hours")
                    val window = next1h ?: next6h ?: continue

                    val symbol = window.getAsJsonObject("summary")
                        ?.get("symbol_code")
                        ?.takeIf { !it.isJsonNull }
                        ?.asString
                        ?.lowercase(Locale.ROOT)
                        .orEmpty()
                    val precipMm = window.getAsJsonObject("details")
                        ?.get("precipitation_amount")
                        ?.takeIf { !it.isJsonNull }
                        ?.asDouble
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?: 0.0
                    val hourlyMm = if (next1h != null) precipMm else (precipMm / 6.0)

                    val precipProb = when {
                        hourlyMm >= 2.0 -> 90
                        hourlyMm >= 0.5 -> 75
                        hourlyMm >= 0.1 -> 60
                        hourlyMm > 0.0 -> 45
                        else -> 0
                    }
                    val symbolProb = when {
                        "thunder" in symbol || "heavyrain" in symbol -> 90
                        "rainshowers" in symbol || "rain" in symbol || "sleet" in symbol -> {
                            if ("light" in symbol) 60 else 75
                        }
                        "partlycloudy" in symbol -> 10
                        "cloudy" in symbol || "fog" in symbol -> 20
                        else -> 5
                    }
                    val slotProb = maxOf(precipProb, symbolProb)
                    if (slotProb > maxProb) maxProb = slotProb
                }
                maxProb.coerceIn(0, 100)
            }.getOrNull()
        }
    }

    private fun formatLocationName(
        city: String,
        region: String,
        countryCode: String,
        lat: Double,
        lon: Double
    ): String {
        val c = city.trim()
        val r = region.trim()
        val cc = countryCode.trim()
        return when {
            c.isNotEmpty() && r.isNotEmpty() && !c.equals(r, ignoreCase = true) -> "$c, $r"
            c.isNotEmpty() && cc.isNotEmpty() -> "$c, $cc"
            c.isNotEmpty() -> c
            r.isNotEmpty() -> r
            else -> String.format(Locale.US, "%.3f, %.3f", lat, lon)
        }
    }
}
