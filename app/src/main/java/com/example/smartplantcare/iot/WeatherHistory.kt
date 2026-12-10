package com.example.smartplantcare.iot

/** Forecast records keep their own timestamps and never manufacture physical sensor samples. */
object WeatherHistory {
    fun merge(days: Map<String, DailyHistorySnapshot>, forecasts: List<DeviceWeather>, deviceId: String): Map<String, DailyHistorySnapshot> {
        val result = days.toMutableMap()
        val byDate = mutableMapOf<String, MutableList<DeviceWeather>>()
        for (forecast in forecasts.sortedBy { it.fetchedAt }) {
            if (!WeatherPolicy.isFresh(forecast, forecast.fetchedAt)) continue
            val start = IotDomainLogic.formatPhDateKey(forecast.fetchedAt)
            val end = IotDomainLogic.formatPhDateKey(forecast.validUntil - 1)
            byDate.getOrPut(start) { mutableListOf() }.add(forecast)
            if (end != start) byDate.getOrPut(end) { mutableListOf() }.add(forecast)
        }
        for ((date, records) in byDate) {
            val day = result[date] ?: DailyHistorySnapshot(deviceId, date)
            result[date] = day.copy(weatherForecasts = records)
        }
        return result
    }

    fun series(day: DailyHistorySnapshot, hourly: Boolean, selectedHour: Int?, now: Long,
               legacy: SegmentedChartSeries): SegmentedChartSeries {
        val forecasts = day.weatherForecasts.sortedBy { it.fetchedAt }
        if (forecasts.isEmpty()) return legacy
        val segments = mutableListOf<List<ChartDataPoint>>()
        // Preserve legacy chart values recorded before Android took over weather history.
        segments.addAll(legacy.segments.map { points -> points.filter { it.epochMs < forecasts.first().fetchedAt } }
            .filter { it.isNotEmpty() })
        for ((index, forecast) in forecasts.withIndex()) {
            val end = minOf(forecast.validUntil, forecasts.getOrNull(index + 1)?.fetchedAt ?: Long.MAX_VALUE, now + 1)
            if (end <= forecast.fetchedAt) continue
            val points = mutableListOf<ChartDataPoint>()
            var timestamp = forecast.fetchedAt
            while (timestamp < end) {
                val minute = IotDomainLogic.phMinuteOfDay(timestamp)
                if (IotDomainLogic.formatPhDateKey(timestamp) == day.dateKey &&
                    (hourly || selectedHour == null || minute / 60 == selectedHour)) {
                    val x = if (!hourly && selectedHour != null) (minute % 60).toFloat() else minute / 60f
                    points.add(ChartDataPoint(x, forecast.rainProbabilityPct.toFloat(), timestamp, minute / 60, minute))
                }
                timestamp = (timestamp / 60_000 + 1) * 60_000
            }
            if (points.isNotEmpty()) segments.add(points)
        }
        return SegmentedChartSeries(segments, emptyList())
    }
}
