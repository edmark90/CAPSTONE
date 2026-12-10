package com.example.smartplantcare.iot

import org.junit.Assert.*
import org.junit.Test

class WeatherHistoryTest {
    private val time = 1_800_000_000_000L
    private val forecast = DeviceWeather(valid = true, rainProbabilityPct = 80,
        fetchedAt = time, validUntil = time + WeatherPolicy.MAX_AGE_MS)

    @Test fun expirationAndClockValidation() {
        assertTrue(WeatherPolicy.isFresh(forecast, time))
        assertFalse(WeatherPolicy.isFresh(forecast, forecast.validUntil))
        assertFalse(WeatherPolicy.isFresh(forecast, time - 1))
        assertFalse(WeatherPolicy.isFresh(forecast.copy(validUntil = forecast.validUntil + 1), time))
        assertFalse(WeatherPolicy.isFresh(forecast.copy(rainProbabilityPct = 101), time))
        assertFalse(WeatherPolicy.isFresh(forecast.copy(valid = false), time))
    }

    @Test fun savedCoordinatesMustBeValid() {
        assertTrue(WeatherPolicy.hasCoordinates(14.5995, 120.9842))
        assertFalse(WeatherPolicy.hasCoordinates(0.0, 0.0))
        assertFalse(WeatherPolicy.hasCoordinates(Double.NaN, 120.0))
        assertFalse(WeatherPolicy.hasCoordinates(91.0, 120.0))
    }

    @Test fun weatherHistoryWorksWithoutOnlineHardwareOrPhysicalReadings() {
        val date = IotDomainLogic.formatPhDateKey(time)
        val day = WeatherHistory.merge(emptyMap(), listOf(forecast), "box").getValue(date)
        assertTrue(day.hasAnyRecord)
        assertTrue(day.minutes.isEmpty())
        assertTrue(day.hours.isEmpty())
        val series = WeatherHistory.series(day, false, null, forecast.validUntil + 60_000,
            SegmentedChartSeries(emptyList(), emptyList()))
        assertTrue(series.totalPoints > 0)
        assertTrue(series.segments.flatten().all { it.epochMs < forecast.validUntil && it.value == 80f })
    }

    @Test fun refreshSupersedesOldForecastWithoutChangingPhysicalHistory() {
        val date = IotDomainLogic.formatPhDateKey(time)
        val minute = HistoricalMinuteRecord(1, firstSeenAt = time, lastSeenAt = time, sampleCount = 20, tomatoPct = 42f)
        val original = DailyHistorySnapshot("box", date, minutes = mapOf(1 to minute))
        val next = forecast.copy(fetchedAt = time + 900_000, validUntil = time + 4_500_000, rainProbabilityPct = 10)
        val day = WeatherHistory.merge(mapOf(date to original), listOf(forecast, next), "box").getValue(date)
        assertEquals(original.minutes, day.minutes)
        val points = WeatherHistory.series(day, true, null, time + 1_800_000,
            SegmentedChartSeries(emptyList(), emptyList())).segments.flatten()
        assertTrue(points.filter { it.epochMs >= next.fetchedAt }.all { it.value == 10f })
    }
}
