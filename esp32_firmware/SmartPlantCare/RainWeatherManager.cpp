#include "RainWeatherManager.h"
#include <esp_attr.h>
#include <esp_system.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

namespace {
constexpr const char* RAIN_NVS_NS    = "spc_rain";
constexpr uint32_t    RAIN_RTC_MAGIC = 0x5241494EUL;

struct RtcRainState {
  uint32_t magic;
  bool     suspended;
  bool     offlineSuspended;
};

RTC_NOINIT_ATTR RtcRainState gRtcRainState;
}  // namespace

void RainWeatherManager::begin(bool wetIsLow) {
  wetIsLow_ = wetIsLow;
  pinMode(Pins::RAIN_DO, INPUT_PULLUP);
  lastSampleAtMs_ = millis();
  status_         = RainGateStatus();
  loadPersistedSuspension();
}

void RainWeatherManager::loadPersistedSuspension() {
  bool restoredSusp    = false;
  bool restoredOffline = false;

  const esp_reset_reason_t rst = esp_reset_reason();
  if (rst != ESP_RST_POWERON && gRtcRainState.magic == RAIN_RTC_MAGIC) {
    restoredSusp    = gRtcRainState.suspended;
    restoredOffline = gRtcRainState.offlineSuspended;
  } else {
    Preferences prefs;
    if (prefs.begin(RAIN_NVS_NS, true)) {
      restoredSusp    = prefs.getBool("susp", false);
      restoredOffline = prefs.getBool("offSusp", false);
      prefs.end();
    }
  }

  if (restoredSusp) {
    status_.rainSuspensionLatched = true;
    status_.offlineRainSuspended  = restoredOffline;
    status_.dryDurationMs         = 0;
    status_.dryRecovered          = false;
    status_.integrationState      = restoredOffline
                                        ? RainIntegrationState::OFFLINE_RAIN_SUSPENDED
                                        : RainIntegrationState::RAIN_SUSPENDED;
    Serial.println(F("[RAIN] Restored active rain suspension across reboot — requiring full 5m dry recovery."));
  }

  gRtcRainState.magic            = RAIN_RTC_MAGIC;
  gRtcRainState.suspended        = status_.rainSuspensionLatched;
  gRtcRainState.offlineSuspended = status_.offlineRainSuspended;
}

void RainWeatherManager::savePersistedSuspension(bool suspended, bool offlineMode) {
  gRtcRainState.magic            = RAIN_RTC_MAGIC;
  gRtcRainState.suspended        = suspended;
  gRtcRainState.offlineSuspended = offlineMode;

  Preferences prefs;
  if (prefs.begin(RAIN_NVS_NS, false)) {
    if (prefs.getBool("susp", false) != suspended ||
        prefs.getBool("offSusp", false) != offlineMode) {
      prefs.putBool("susp", suspended);
      prefs.putBool("offSusp", offlineMode);
    }
    prefs.end();
  }
}

void RainWeatherManager::injectSimulatedRainWet(bool wet, bool enableSimulation) {
  simEnabled_ = enableSimulation;
  simWet_     = wet;
}

void RainWeatherManager::sampleRainSensor(uint32_t nowMs, const RuntimeConfig& cfg) {
  wetIsLow_ = cfg.rainWetIsLow;
  const uint32_t dt = (lastSampleAtMs_ == 0) ? 0 : uint32_t(nowMs - lastSampleAtMs_);
  lastSampleAtMs_   = nowMs;

  const int rawLevel = digitalRead(Pins::RAIN_DO);
  const bool isWet   = simEnabled_ ? simWet_ : (wetIsLow_ ? (rawLevel == LOW) : (rawLevel == HIGH));

  status_.rawWet      = isWet;
  status_.sensorValid = true;

  const uint32_t wetConfirmTarget =
      (cfg.wetConfirmMs >= 3000UL) ? cfg.wetConfirmMs : Config::DEFAULT_RAIN_WET_CONFIRM_MS;
  const uint32_t dryRecoverTarget =
      (cfg.dryRecoverMs >= 15000UL) ? cfg.dryRecoverMs : Config::DEFAULT_RAIN_DRY_RECOVER_MS;

  constexpr uint32_t MAX_SATURATED_DURATION_MS = 0x7FFFFFFFUL;
  if (isWet) {
    status_.wetDurationMs = (dt > MAX_SATURATED_DURATION_MS - status_.wetDurationMs)
                                ? MAX_SATURATED_DURATION_MS
                                : (status_.wetDurationMs + dt);
    status_.dryDurationMs  = 0;
    status_.dryRecovered   = false;

    if (status_.wetDurationMs >= wetConfirmTarget) {
      status_.wetConfirmed = true;
      status_.sensorState  = RainSensorState::WET_CONFIRMED;
    } else {
      status_.wetConfirmed = false;
      status_.sensorState  = RainSensorState::WET_UNCONFIRMED;
    }
  } else {
    status_.dryDurationMs = (dt > MAX_SATURATED_DURATION_MS - status_.dryDurationMs)
                                ? MAX_SATURATED_DURATION_MS
                                : (status_.dryDurationMs + dt);
    status_.wetDurationMs  = 0;
    status_.wetConfirmed   = false;
    status_.sensorState    = RainSensorState::DRY;
    splashWarningSent_     = false;

    if (status_.dryDurationMs >= dryRecoverTarget) {
      status_.dryRecovered = true;
    }
  }

  if (status_.rainSuspensionLatched) {
    if (isWet) {
      status_.recoveryRemainingSec = dryRecoverTarget / 1000UL;
    } else if (status_.dryDurationMs >= dryRecoverTarget) {
      status_.recoveryRemainingSec = 0;
    } else {
      status_.recoveryRemainingSec =
          (dryRecoverTarget - status_.dryDurationMs + 999UL) / 1000UL;
    }
  } else {
    status_.recoveryRemainingSec = 0;
  }
}

void RainWeatherManager::updateWeatherSnapshot(bool valid,
                                               int probabilityPct,
                                               uint64_t fetchedAtEpochMs,
                                               uint64_t validUntilEpochMs,
                                               uint32_t nowMs,
                                               const char* windowLabel,
                                               const char* locationName) {
  const bool plausibleProb = (probabilityPct >= 0 && probabilityPct <= 100);
  weather_.valid              = valid && plausibleProb;
  weather_.probabilityPct     = weather_.valid ? probabilityPct : -1;
  weather_.fetchedAtEpochMs   = fetchedAtEpochMs;
  weather_.validUntilEpochMs  = validUntilEpochMs;
  weather_.receivedAtUptimeMs = nowMs;
  weather_.fresh              = weather_.valid;

  if (windowLabel && windowLabel[0] != '\0') {
    snprintf(weather_.windowLabel, sizeof(weather_.windowLabel), "%s", windowLabel);
  }
  if (locationName && locationName[0] != '\0') {
    snprintf(weather_.locationName, sizeof(weather_.locationName), "%s", locationName);
  }
}

bool RainWeatherManager::evaluateRainGate(uint32_t nowMs,
                                          const RuntimeConfig& cfg,
                                          BuzzerManager& buzzer,
                                          EventNotificationManager& events) {
  // 1. Evaluate weather freshness using BOTH local uptime age and cloud validUntilEpochMs
  if (weather_.valid) {
    const uint32_t ageMs = uint32_t(nowMs - weather_.receivedAtUptimeMs);
    bool withinLocalTtl  = (ageMs <= Config::DEFAULT_WEATHER_MAX_AGE_MS);
    bool withinCloudTtl  = true;
    if (weather_.validUntilEpochMs > 1700000000000ULL) {
      time_t nowSec = time(nullptr);
      if (nowSec > 1700000000L) {
        const uint64_t nowEpochMs = static_cast<uint64_t>(nowSec) * 1000ULL;
        withinCloudTtl = (nowEpochMs <= weather_.validUntilEpochMs);
      }
    }
    weather_.fresh = withinLocalTtl && withinCloudTtl;
  } else {
    weather_.fresh = false;
  }

  // 2. Indoor mode clears outdoor rain states cleanly (including if booted directly in Indoor mode)
  if (cfg.mode == DeviceMode::INDOOR) {
    if (status_.rainSuspensionLatched) {
      status_.rainSuspensionLatched = false;
      status_.offlineRainSuspended  = false;
      status_.recoveryRemainingSec  = 0;
      savePersistedSuspension(false, false);
      buzzer.clearEventLatch(BuzzerEventId::CONFIRMED_RAIN_SUSPEND);
      events.enqueueEvent("RAIN_SUSPENSION_CLEARED",
                          EventSeverity::INFO,
                          "Switched to Indoor Mode",
                          "Outdoor rain suspension cleared after switching to Indoor mode.");
    }
    status_.integrationState        = RainIntegrationState::NORMAL;
    status_.forecastAdvisoryActive  = false;
    status_.weatherUnavailableFault = false;
    status_.weatherMetBeforeWet     = false;
    status_.accidentalWet           = false;
    lastEvaluatedMode_              = cfg.mode;
    return false;
  }
  lastEvaluatedMode_ = cfg.mode;

  const bool weatherAvailable = weather_.valid && weather_.fresh && (weather_.probabilityPct >= 0);
  const int  rainProb         = weather_.probabilityPct;
  const int  thresholdPct     = constrain(cfg.rainThresholdPct, 10, 100);
  const bool forecastHigh     = weatherAvailable && (rainProb >= thresholdPct);
  const bool wetConfirmed     = status_.wetConfirmed;

  // Track weather unavailability without faking 0% probability
  if (!weatherAvailable) {
    status_.weatherUnavailableFault = true;
    const bool faultCooldownReady = (lastWeatherFaultEventMs_ == 0) ||
                                    (uint32_t(nowMs - lastWeatherFaultEventMs_) >= 900000UL);
    if (!weatherFaultSent_ && faultCooldownReady) {
      weatherFaultSent_        = true;
      lastWeatherFaultEventMs_ = (nowMs == 0) ? 1UL : nowMs;
      Serial.println(F("[RAIN] Weather forecast unavailable/stale — running in safe local sensor fallback mode."));
    }
  } else {
    status_.weatherUnavailableFault = false;
    weatherFaultSent_               = false;
  }

  // ─── 3. Scenario D: Active Suspension Hold & 5-Minute Continuous Dry Recovery ─
  // Once suspended, lower forecast NEVER prematurely clears suspension while sensor is wet or <5m dry.
  if (status_.rainSuspensionLatched) {
    status_.accidentalWet          = false;
    status_.forecastAdvisoryActive = false;

    // Upgrade offline suspension to weather-confirmed suspension if forecast arrives >= threshold
    if (status_.offlineRainSuspended && forecastHigh) {
      status_.offlineRainSuspended = false;
      savePersistedSuspension(true, false);
    }
    status_.integrationState = status_.offlineRainSuspended
                                   ? RainIntegrationState::OFFLINE_RAIN_SUSPENDED
                                   : RainIntegrationState::RAIN_SUSPENDED;

    if (status_.dryRecovered) {
      // Continuously dry for full cfg.dryRecoverMs (default 5 minutes)!
      status_.rainSuspensionLatched = false;
      status_.offlineRainSuspended  = false;
      status_.recoveryRemainingSec  = 0;
      savePersistedSuspension(false, false);
      buzzer.clearEventLatch(BuzzerEventId::CONFIRMED_RAIN_SUSPEND);

      // Determine post-recovery state: return to RAIN_MONITORING if forecast remains >= threshold!
      if (forecastHigh) {
        status_.integrationState       = RainIntegrationState::RAIN_MONITORING;
        status_.forecastAdvisoryActive = true;
        forecastAdvisorySent_          = true;  // Avoid immediate duplicate Scenario B toast right after clear
      } else if (!weatherAvailable) {
        status_.integrationState       = RainIntegrationState::OFFLINE_FALLBACK;
        status_.forecastAdvisoryActive = false;
      } else {
        status_.integrationState       = RainIntegrationState::NORMAL;
        status_.forecastAdvisoryActive = false;
        forecastAdvisorySent_          = false;
      }

      Serial.printf("[RAIN] Suspension LIFTED after %lu s continuous dry -> state=%s\n",
                    static_cast<unsigned long>(cfg.dryRecoverMs / 1000UL),
                    rainIntegrationStateString(status_.integrationState));

      events.enqueueEvent("RAIN_SUSPENSION_CLEARED",
                          EventSeverity::INFO,
                          "Rain Suspension Lifted",
                          "Rain is no longer detected. Irrigation suspension has been lifted.",
                          nullptr,
                          weatherAvailable ? static_cast<float>(rainProb) : NAN);
    }
    return false;
  }

  // ─── 4. Scenario C: Forecast >= Threshold AND Sensor Wet Confirmed (Any Order!) ─
  if (forecastHigh && wetConfirmed) {
    status_.rainSuspensionLatched  = true;
    status_.offlineRainSuspended   = false;
    status_.accidentalWet          = false;
    status_.forecastAdvisoryActive = false;
    status_.weatherMetBeforeWet    = true;
    status_.integrationState       = RainIntegrationState::RAIN_SUSPENDED;
    status_.recoveryRemainingSec   = cfg.dryRecoverMs / 1000UL;
    savePersistedSuspension(true, false);

    buzzer.triggerEventTransition(BuzzerEventId::CONFIRMED_RAIN_SUSPEND);

    Serial.printf("[RAIN] Scenario C CONFIRMED RAIN SUSPENSION (forecast=%d%% >= %d%%, sensor wet >= %lu s)\n",
                  rainProb, thresholdPct,
                  static_cast<unsigned long>(cfg.wetConfirmMs / 1000UL));

    events.enqueueEvent("RAIN_SUSPENSION_STARTED",
                        EventSeverity::CRITICAL,
                        "Rain Confirmed - Irrigation Paused",
                        "Rain confirmed. Irrigation has been temporarily suspended to prevent overwatering.",
                        nullptr,
                        static_cast<float>(rainProb));
    return true;
  }

  // ─── 5. Scenario E (Offline Sustained Wetness): Conservative Local Rain Pause ─
  if (!weatherAvailable && wetConfirmed) {
    status_.rainSuspensionLatched  = true;
    status_.offlineRainSuspended   = true;
    status_.accidentalWet          = false;
    status_.forecastAdvisoryActive = false;
    status_.integrationState       = RainIntegrationState::OFFLINE_RAIN_SUSPENDED;
    status_.recoveryRemainingSec   = cfg.dryRecoverMs / 1000UL;
    savePersistedSuspension(true, true);

    buzzer.triggerEventTransition(BuzzerEventId::CONFIRMED_RAIN_SUSPEND);

    Serial.println(F("[RAIN] Scenario E OFFLINE RAIN SUSPENSION (weather unavailable + sustained wet sensor)."));

    events.enqueueEvent("RAIN_SUSPENSION_STARTED",
                        EventSeverity::WARNING,
                        "Rain Detected (Offline Fallback)",
                        "Sustained water detected while weather data is unavailable. Irrigation paused conservatively until sensor dries.",
                        nullptr);
    return true;
  }

  // ─── 6. Scenario A: Sensor Wet + Valid Forecast < Threshold -> Splash Warning ─
  const uint32_t splashDebounceMs =
      (cfg.wetConfirmMs < Config::DEFAULT_RAIN_SPLASH_CONFIRM_MS)
          ? cfg.wetConfirmMs
          : Config::DEFAULT_RAIN_SPLASH_CONFIRM_MS;
  const bool sustainedSplashWet = status_.rawWet && (status_.wetDurationMs >= splashDebounceMs);

  if (weatherAvailable && !forecastHigh && sustainedSplashWet) {
    status_.accidentalWet          = true;
    status_.forecastAdvisoryActive = false;
    status_.integrationState       = RainIntegrationState::SPLASH_WARNING;

    if (!splashWarningSent_) {
      splashWarningSent_ = true;
      char msg[144];
      snprintf(msg, sizeof(msg),
               "Water detected on rain sensor, but forecast (%d%% < %d%%) is below threshold. Please check for splashing.",
               rainProb, thresholdPct);
      Serial.printf("[RAIN] Scenario A SPLASH_WARNING (forecast=%d%% < %d%%, irrigation continues)\n",
                    rainProb, thresholdPct);
      events.enqueueEvent("RAIN_SENSOR_WET",
                          EventSeverity::INFO,
                          "Unexpected Water on Rain Sensor",
                          msg,
                          nullptr,
                          static_cast<float>(rainProb));
    }
    return false;
  }

  status_.accidentalWet = false;

  // ─── 7. Scenario B: Forecast >= Threshold + Sensor Dry -> Rain Monitoring ───
  if (forecastHigh && !wetConfirmed) {
    status_.forecastAdvisoryActive = true;
    status_.weatherMetBeforeWet    = true;
    status_.integrationState       = RainIntegrationState::RAIN_MONITORING;

    const bool advCooldownReady = (lastAdvisoryEventMs_ == 0) ||
                                  (uint32_t(nowMs - lastAdvisoryEventMs_) >= 900000UL);
    if (!forecastAdvisorySent_ && advCooldownReady && !status_.rawWet) {
      forecastAdvisorySent_ = true;
      lastAdvisoryEventMs_  = (nowMs == 0) ? 1UL : nowMs;
      char msg[144];
      snprintf(msg, sizeof(msg),
               "High chance of rain detected (%d%% >= %d%%). Waiting for physical rain confirmation.",
               rainProb, thresholdPct);
      Serial.printf("[RAIN] Scenario B RAIN_MONITORING (forecast=%d%% >= %d%%, sensor dry)\n",
                    rainProb, thresholdPct);
      events.enqueueEvent("FORECAST_RAIN_RISK",
                          EventSeverity::INFO,
                          "High Chance of Rain",
                          msg,
                          nullptr,
                          static_cast<float>(rainProb));
    }
    return false;
  }

  // ─── 8. Clear / Offline Dry Fallback ───────────────────────────────────────
  status_.forecastAdvisoryActive = false;
  if (weatherAvailable && rainProb < thresholdPct) {
    forecastAdvisorySent_ = false;
  }
  status_.integrationState = weatherAvailable
                                 ? RainIntegrationState::NORMAL
                                 : RainIntegrationState::OFFLINE_FALLBACK;
  return false;
}

bool RainWeatherManager::isAutoWateringAllowedByWeather(const RuntimeConfig& cfg) const {
  if (cfg.mode == DeviceMode::INDOOR) {
    return true;
  }
  if (status_.rainSuspensionLatched) {
    return false;
  }
  if (Config::BLOCK_OUTDOOR_AUTO_ON_RAIN_FAULT && !status_.sensorValid) {
    return false;
  }
  // Scenario E: When weather is unavailable/stale and physical rain sensor is dry,
  // allow safe local automatic irrigation using soil moisture & reservoir sensors.
  return true;
}

bool RainWeatherManager::isIrrigationSuspendedByRain(const RuntimeConfig& cfg) const {
  return (cfg.mode == DeviceMode::OUTDOOR) && status_.rainSuspensionLatched;
}
