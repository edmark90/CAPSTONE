package com.example.smartplantcare.iot

object WeatherPolicy {
    const val REFRESH_MS = 15 * 60_000L
    const val MAX_AGE_MS = 60 * 60_000L

    fun isFresh(weather: DeviceWeather, now: Long): Boolean =
        weather.valid && weather.rainProbabilityPct in 0..100 &&
            weather.fetchedAt > 1_700_000_000_000L &&
            now >= weather.fetchedAt && now - weather.fetchedAt < MAX_AGE_MS &&
            weather.validUntil > now && weather.validUntil <= weather.fetchedAt + MAX_AGE_MS

    fun hasCoordinates(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 &&
            (lat != 0.0 || lon != 0.0)
}
