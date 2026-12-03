package com.example.smartplantcare

import com.example.smartplantcare.ML.DetectionResult
import com.example.smartplantcare.ML.DiseaseFilter
import com.example.smartplantcare.ML.LeafClassifier
import com.example.smartplantcare.ML.PlantIdentifier
import com.example.smartplantcare.ML.PlantPrediction
import com.example.smartplantcare.ML.PlantType
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.ImageUtils
import com.example.smartplantcare.data.RejectedReason
import com.example.smartplantcare.iot.CommandResult
import com.example.smartplantcare.iot.DailyHistorySnapshot
import com.example.smartplantcare.iot.DeviceEvent
import com.example.smartplantcare.iot.DeviceStatus
import com.example.smartplantcare.iot.DeviceTelemetry
import com.example.smartplantcare.iot.HistoricalMinuteRecord
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.iot.WifiWeatherLocationClient
import com.example.smartplantcare.notification.AlertPreferences
import com.example.smartplantcare.notification.IotAlertCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tensorflow.lite.DataType
import java.util.Locale

class AuditStabilizationRegressionTest {

    // BUG-21: Config range clamping order (never throws IllegalArgumentException on inverted bounds)
    @Test
    fun clampReservoirGapRange_handlesInvertedBoundsWithoutThrowing() {
        val (fullGap, emptyGap) = IotDomainLogic.clampReservoirGapRange(fullGapIn = 4.0f, emptyGapIn = 2.0f)
        assertEquals(3.0f, emptyGap, 0.001f)
        assertEquals(2.5f, fullGap, 0.001f)
        assertTrue(fullGap <= emptyGap - 0.5f)
    }

    @Test
    fun clampCropMoistureRange_handlesInvertedBoundsWithoutThrowing() {
        val (startPct, stopPct) = IotDomainLogic.clampCropMoistureRange(startPct = 90f, stopPct = 10f)
        assertEquals(80f, startPct, 0.001f)
        assertEquals(85f, stopPct, 0.001f)
        assertTrue(stopPct >= startPct + 5f)
    }

    // BUG-17: Snapshot monotonicity rejects regressive same-boot timestamps, accepts reboot/state change
    @Test
    fun isSnapshotNewerOrChanged_rejectsRegressiveSameBootAndAcceptsReboot() {
        val current = LiveDeviceSnapshot(
            deviceId = "spc-unit-0001",
            status = DeviceStatus(online = true, bootId = "boot-A", lastSeenAt = 1_750_000_020_000L),
            telemetry = DeviceTelemetry(updatedAt = 1_750_000_020_000L),
            isFromLocalCache = false
        )
        val regressiveSameBoot = current.copy(
            status = current.status.copy(lastSeenAt = 1_750_000_010_000L),
            telemetry = current.telemetry.copy(updatedAt = 1_750_000_010_000L)
        )
        assertFalse(IotDomainLogic.isSnapshotNewerOrChanged(regressiveSameBoot, current))

        val rebooted = current.copy(
            status = current.status.copy(bootId = "boot-B", lastSeenAt = 1_750_000_015_000L),
            telemetry = current.telemetry.copy(updatedAt = 1_750_000_015_000L)
        )
        assertTrue(IotDomainLogic.isSnapshotNewerOrChanged(rebooted, current))

        // New commandResults MUST NEVER be dropped even when status.lastSeenAt hasn't advanced yet
        val withNewAck = regressiveSameBoot.copy(
            commandResults = mapOf(
                "cmd_123" to CommandResult("cmd_123", "ACCEPTED", "Queued for valve opening", 1_750_000_021_000L)
            )
        )
        assertTrue(IotDomainLogic.isSnapshotNewerOrChanged(withNewAck, current))
    }

    @Test
    fun computeCommandTimeouts_separatesAckLatencyFromIrrigationDuration() {
        val (ack4, done4) = IotDomainLogic.computeCommandTimeouts(4_000L)
        val (ack8, done8) = IotDomainLogic.computeCommandTimeouts(8_000L)
        val (ack12, done12) = IotDomainLogic.computeCommandTimeouts(12_000L)

        assertEquals(25_000L, ack4)
        assertEquals(25_000L, ack8)
        assertEquals(25_000L, ack12)
        assertEquals(44_000L, done4)
        assertEquals(48_000L, done8)
        assertEquals(52_000L, done12)
        assertTrue(done12 > done8 && done8 > done4)
    }

    @Test
    fun clampPulseDurationMs_preservesExact4s8s12sDurations() {
        assertEquals(4_000L, IotDomainLogic.clampPulseDurationMs(4_000L))
        assertEquals(8_000L, IotDomainLogic.clampPulseDurationMs(8_000L))
        assertEquals(12_000L, IotDomainLogic.clampPulseDurationMs(12_000L))
    }

    // BUG-40: Legacy irrigation minuteOfDay reflects startedAt (createdAt - 4s) and avoids duplicate gaps
    @Test
    fun mergeLegacyIrrigationEventsIntoHistory_computesMinuteOfDayFromStartedAt() {
        // 2026-06-15 00:01:02 PHT (UTC+8) = 2026-06-14 16:01:02 UTC
        // Subtracting 4 seconds crosses backward into minute 0 (00:00:58 PHT)
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("GMT+8")).apply {
            set(2026, java.util.Calendar.JUNE, 15, 0, 1, 2)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val endedAtMs = cal.timeInMillis
        val dateKey = IotDomainLogic.formatPhDateKey(endedAtMs)

        val event = DeviceEvent(
            eventId = "ev-1",
            type = "IRRIGATION_COMPLETED",
            severity = "INFO",
            title = "Watered",
            message = "Auto watering done",
            crop = "tomato",
            createdAt = endedAtMs
        )
        val merged = IotDomainLogic.mergeLegacyIrrigationEventsIntoHistory(
            deviceId = "spc-unit-0001",
            historyByDate = emptyMap(),
            events = listOf(event),
            validDateKeys = setOf(dateKey)
        )
        val item = merged[dateKey]?.irrigations?.singleOrNull()
        assertTrue(item != null)
        assertEquals(endedAtMs - 4_000L, item!!.startedAt)
        assertEquals(0, item.minuteOfDay)
    }

    @Test
    fun buildSegmentedMinuteSeries_doesNotDuplicateGapAfterSensorFault() {
        val baseTs = 1_750_000_000_000L
        val m0 = HistoricalMinuteRecord(
            minuteOfDay = 60,
            sampleCount = 1,
            firstSeenAt = baseTs,
            lastSeenAt = baseTs,
            temperatureC = 28.0f
        )
        // Missing minute 61 -> triggers gap from 60 -> 62, minute 62 has sensor fault (temperatureC = null)
        val m2Fault = HistoricalMinuteRecord(
            minuteOfDay = 62,
            sampleCount = 1,
            firstSeenAt = baseTs + 120_000L,
            lastSeenAt = baseTs + 120_000L,
            temperatureC = null
        )
        // Minute 63 recovers valid value
        val m3 = HistoricalMinuteRecord(
            minuteOfDay = 63,
            sampleCount = 1,
            firstSeenAt = baseTs + 180_000L,
            lastSeenAt = baseTs + 180_000L,
            temperatureC = 29.0f
        )
        val day = DailyHistorySnapshot(
            deviceId = "spc-unit-0001",
            dateKey = "2026-06-15",
            minutes = mapOf(60 to m0, 62 to m2Fault, 63 to m3)
        )
        val series = IotDomainLogic.buildSegmentedMinuteSeries(
            day = day,
            selectedHour = 1,
            isToday = false
        ) { it.temperatureC }

        assertEquals(2, series.segments.size)
        assertEquals(1, series.gaps.size)
    }

    // BUG-24: DiseaseFilter pre-normalization mass guard & NaN sanitization
    @Test
    fun diseaseFilter_skipsRenormalizationWhenValidPlantMassBelowThreshold() {
        val probs = FloatArray(22) { 0f }
        // Almost all mass is in Tomato (indices 12..21), tiny noise in Chili (index 0)
        probs[0] = 0.02f
        probs[1] = Float.NaN
        probs[12] = 0.96f

        val filtered = DiseaseFilter.filterProbabilities(probs, PlantType.CHILI)
        assertEquals(0.02f, filtered[0], 0.0001f)
        assertEquals(0.0f, filtered[1], 0.0001f)
        assertEquals(0.0f, filtered[12], 0.0001f)
    }

    @Test
    fun diseaseFilter_renormalizesWhenValidPlantMassMeetsThreshold() {
        val probs = FloatArray(22) { 0f }
        probs[0] = 0.30f
        probs[1] = 0.10f
        probs[12] = 0.60f

        val filtered = DiseaseFilter.filterProbabilities(probs, PlantType.CHILI)
        assertEquals(0.75f, filtered[0], 0.001f)
        assertEquals(0.25f, filtered[1], 0.001f)
    }

    // BUG-24: LeafClassifier rejects NaN confidence/margin instead of bypassing thresholds
    @Test
    fun leafClassifier_rejectsNaNConfidenceAndMargin() {
        val nanConf = LeafClassifier.evaluateClassificationScores(
            top1Index = 12,
            top1ClassName = "Tomato___Early_blight",
            top1Confidence = Float.NaN,
            top2ClassName = "Tomato___Late_blight",
            top2Confidence = 0.1f,
            margin = 0.5f
        )
        assertTrue(nanConf is ClassificationResult.Rejected)
        assertEquals(RejectedReason.UnknownLeaf, (nanConf as ClassificationResult.Rejected).reason)

        val nanMargin = LeafClassifier.evaluateClassificationScores(
            top1Index = 12,
            top1ClassName = "Tomato___Early_blight",
            top1Confidence = 0.90f,
            top2ClassName = "Tomato___Late_blight",
            top2Confidence = Float.NaN,
            margin = Float.NaN
        )
        assertTrue(nanMargin is ClassificationResult.Rejected)
        assertEquals(RejectedReason.UnknownLeaf, (nanMargin as ClassificationResult.Rejected).reason)

        val accepted = LeafClassifier.evaluateClassificationScores(
            top1Index = 12,
            top1ClassName = "Tomato___Early_blight",
            top1Confidence = 0.88f,
            top2ClassName = "Tomato___Late_blight",
            top2Confidence = 0.10f,
            margin = 0.78f
        )
        assertTrue(accepted is ClassificationResult.Accepted)
    }

    // BUG-24: PlantIdentifier quantization uses roundToInt() and survives zero scale
    @Test
    fun plantIdentifier_quantizeChannelValue_roundsNearestAndGuardsZeroScale() {
        // 127 / 255.0f = 0.49803922; / 0.003921569 = 127.0 -> rounds cleanly
        val rounded = PlantIdentifier.quantizeChannelValue(
            pixelValue = 255,
            dataType = DataType.UINT8,
            scale = 1.0f / 255.0f,
            zeroPoint = 0
        )
        assertEquals(255, rounded.toInt() and 0xFF)

        // Halfway value rounds up instead of truncating toward zero
        val halfUp = PlantIdentifier.quantizeChannelValue(
            pixelValue = 128,
            dataType = DataType.INT8,
            scale = 1.0f / 127.0f,
            zeroPoint = -128
        )
        // realValue = 128/255 = 0.5019608; 0.5019608*127 - 128 = -64.2509 -> rounds to -64
        assertEquals(-64, halfUp.toInt())

        // Zero scale does not produce NaN or crash
        val safeZeroScale = PlantIdentifier.quantizeChannelValue(
            pixelValue = 200,
            dataType = DataType.UINT8,
            scale = 0.0f,
            zeroPoint = 10
        )
        assertEquals(11, safeZeroScale.toInt() and 0xFF)
    }

    // BUG-24: DetectionResult.DiseaseRejected must report isPlantIdentified = true
    @Test
    fun detectionResult_diseaseRejected_reportsPlantIdentifiedTrue() {
        val pred = PlantPrediction(plantType = PlantType.TOMATO, confidence = 0.92f, classIndex = 2)
        val result = DetectionResult.DiseaseRejected(plantPrediction = pred, message = "Low disease confidence")
        assertTrue(result.isPlantIdentified)
        assertFalse(result.isSuccess)
    }

    // BUG-36: AlertPreferences classifies RESERVOIR_SENSOR_FAULT under DEVICE_HEALTH even under Turkish locale
    @Test
    fun alertPreferences_classifiesSensorFaultUnderDeviceHealth_localeSafely() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            assertEquals(
                IotAlertCategory.DEVICE_HEALTH,
                AlertPreferences.classifyEventCategory("RESERVOIR_SENSOR_FAULT")
            )
            assertEquals(
                IotAlertCategory.DEVICE_HEALTH,
                AlertPreferences.classifyEventCategory("irrigation_lockout")
            )
            assertEquals(
                IotAlertCategory.WATER_TANK,
                AlertPreferences.classifyEventCategory("RESERVOIR_EMPTY")
            )
            assertEquals(
                IotAlertCategory.IRRIGATION_RAIN,
                AlertPreferences.classifyEventCategory("irrigation_completed")
            )
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    // BUG-35: ImageUtils.calculateInSampleSize guards non-positive requested dimensions (no infinite loop)
    @Test
    fun imageUtils_calculateInSampleSize_guardsZeroDimensions() {
        assertEquals(1, ImageUtils.calculateInSampleSize(4000, 3000, 0, 0))
        assertEquals(1, ImageUtils.calculateInSampleSize(4000, 3000, -100, 500))
        assertEquals(4, ImageUtils.calculateInSampleSize(4000, 3000, 500, 500))
    }

    // Weather fallback: MET Norway compact forecast parser produces accurate 3h max rain probabilities
    @Test
    fun metNoParser_parsesClearLightRainHeavyRainAndInvalidJson() {
        val partlyCloudyJson = """
            {
              "properties": {
                "timeseries": [
                  {
                    "data": {
                      "next_1_hours": {
                        "summary": { "symbol_code": "partlycloudy_day" },
                        "details": { "precipitation_amount": 0.0 }
                      }
                    }
                  },
                  {
                    "data": {
                      "next_1_hours": {
                        "summary": { "symbol_code": "clearsky_day" },
                        "details": { "precipitation_amount": 0.0 }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(10, WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct(partlyCloudyJson))

        val lightRainJson = """
            {
              "properties": {
                "timeseries": [
                  {
                    "data": {
                      "next_1_hours": {
                        "summary": { "symbol_code": "partlycloudy_day" },
                        "details": { "precipitation_amount": 0.0 }
                      }
                    }
                  },
                  {
                    "data": {
                      "next_1_hours": {
                        "summary": { "symbol_code": "lightrainshowers_day" },
                        "details": { "precipitation_amount": 0.2 }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(60, WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct(lightRainJson))

        val heavyRainJson = """
            {
              "properties": {
                "timeseries": [
                  {
                    "data": {
                      "next_1_hours": {
                        "summary": { "symbol_code": "heavyrainandthunder" },
                        "details": { "precipitation_amount": 2.5 }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(90, WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct(heavyRainJson))

        assertNull(WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct(""))
        assertNull(WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct("{ invalid json"))
        assertNull(WifiWeatherLocationClient.parseMetNo3hRainProbabilityPct("""{"properties":{"timeseries":[]}}"""))
    }
}
