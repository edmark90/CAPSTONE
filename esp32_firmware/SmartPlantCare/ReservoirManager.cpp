#include "ReservoirManager.h"
#include <esp_attr.h>
#include <esp_system.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

namespace {
constexpr const char* RES_NVS_NS    = "spc_res";
constexpr uint32_t    RES_RTC_MAGIC = 0x52455332UL;

struct RtcReservoirState {
  uint32_t magic;
  bool     emptyLatched;
  bool     immediateNotified;
  uint32_t episodeId;
  uint16_t remindersSent;
};

RTC_NOINIT_ATTR RtcReservoirState gRtcResState;
}  // namespace

void ReservoirManager::begin() {
  pinMode(Pins::ULTRASONIC_TRIG, OUTPUT);
  digitalWrite(Pins::ULTRASONIC_TRIG, LOW);
  pinMode(Pins::ULTRASONIC_ECHO, INPUT);

  reading_            = ReservoirReading();
  sensorFaultLatched_ = true;
  for (uint8_t i = 0; i < PING_RING_SIZE; ++i) {
    pingRing_[i] = NAN;
    pingTsMs_[i] = 0;
  }
  pingWriteIdx_ = 0;
  lastPingAtMs_ = 0;
  loadPersistedEmptyState();
}

void ReservoirManager::serviceUltrasonicPing(uint32_t nowMs) {
  if (simEnabled_) return;
  if (lastPingAtMs_ != 0 && uint32_t(nowMs - lastPingAtMs_) < Config::INTERVAL_RESERVOIR_PING_MS) {
    return;
  }
  lastPingAtMs_ = (nowMs == 0) ? 1UL : nowMs;
  const float sample = measureSingleAirGapInches();
  pingRing_[pingWriteIdx_] = sample;
  pingTsMs_[pingWriteIdx_] = lastPingAtMs_;
  pingWriteIdx_ = static_cast<uint8_t>((pingWriteIdx_ + 1) % PING_RING_SIZE);
}

void ReservoirManager::seedInitialPings() {
  if (simEnabled_) return;
  for (uint8_t i = 0; i < PING_RING_SIZE; ++i) {
    const uint32_t t = millis();
    const float sample = measureSingleAirGapInches();
    pingRing_[pingWriteIdx_] = sample;
    pingTsMs_[pingWriteIdx_] = (t == 0) ? 1UL : t;
    pingWriteIdx_ = static_cast<uint8_t>((pingWriteIdx_ + 1) % PING_RING_SIZE);
    lastPingAtMs_ = (t == 0) ? 1UL : t;
    if (i + 1 < PING_RING_SIZE) {
      delay(65);  // >=60ms acoustic settle during setup() only (before loop() starts)
    }
  }
}

void ReservoirManager::loadPersistedEmptyState() {
  const esp_reset_reason_t rst = esp_reset_reason();
  if (rst != ESP_RST_POWERON && gRtcResState.magic == RES_RTC_MAGIC) {
    emptyLatched_            = gRtcResState.emptyLatched;
    immediateEmptyEventSent_ = gRtcResState.immediateNotified;
    reading_.emptyEpisodeId  = gRtcResState.episodeId;
    remindersSentInEpisode_  = gRtcResState.remindersSent;
    if (emptyLatched_) {
      emptyEpisodeStartMs_  = millis();
      lastReminderSentAtMs_ = millis();
    }
    return;
  }

  Preferences prefs;
  if (prefs.begin(RES_NVS_NS, true)) {
    emptyLatched_            = prefs.getBool("empLat", false);
    reading_.emptyEpisodeId  = prefs.getULong("epId", 0);
    immediateEmptyEventSent_ = emptyLatched_;
    prefs.end();
  }
  remindersSentInEpisode_ = 0;
  if (emptyLatched_) {
    emptyEpisodeStartMs_  = millis();
    lastReminderSentAtMs_ = millis();
  }

  gRtcResState.magic             = RES_RTC_MAGIC;
  gRtcResState.emptyLatched      = emptyLatched_;
  gRtcResState.immediateNotified = immediateEmptyEventSent_;
  gRtcResState.episodeId         = reading_.emptyEpisodeId;
  gRtcResState.remindersSent     = remindersSentInEpisode_;
}

void ReservoirManager::savePersistedEmptyState(bool emptyActive, uint32_t episodeId) {
  gRtcResState.magic             = RES_RTC_MAGIC;
  gRtcResState.emptyLatched      = emptyActive;
  gRtcResState.immediateNotified = immediateEmptyEventSent_;
  gRtcResState.episodeId         = episodeId;
  gRtcResState.remindersSent     = remindersSentInEpisode_;

  Preferences prefs;
  if (prefs.begin(RES_NVS_NS, false)) {
    const bool prevLat = prefs.getBool("empLat", false);
    const uint32_t prevEp = prefs.getULong("epId", 0);
    if (prevLat != emptyActive || prevEp != episodeId) {
      prefs.putBool("empLat", emptyActive);
      prefs.putULong("epId", episodeId);
    }
    prefs.end();
  }
}

void ReservoirManager::injectSimulatedAirGapInches(float simulatedGapInches, bool enableSimulation) {
  simEnabled_      = enableSimulation;
  simAirGapInches_ = simulatedGapInches;
}

bool ReservoirManager::sampleAndEvaluate(uint32_t nowMs,
                                         const RuntimeConfig& cfg,
                                         BuzzerManager& buzzer,
                                         EventNotificationManager& events,
                                         const char* otherRestrictionReason) {
  // Expire temporary REFILL_CONFIRMED celebration banner cleanly into NORMAL
  if (reading_.refillConfirmed && refillBannerUntilMs_ != 0 &&
      int32_t(nowMs - refillBannerUntilMs_) >= 0) {
    reading_.refillConfirmed = false;
    refillBannerUntilMs_     = 0;
  }

  const float gapIn = simEnabled_ ? simAirGapInches_ : measureMedianAirGapInches();

  // Validate calibration geometry and physical HC-SR04 echo bounds
  const bool calValid = isfinite(cfg.reservoirFullGapIn) &&
                        isfinite(cfg.reservoirEmptyGapIn) &&
                        (cfg.reservoirEmptyGapIn > cfg.reservoirFullGapIn + 0.5f);
  const bool gapValid = isfinite(gapIn) &&
                        gapIn >= Config::DEFAULT_RESERVOIR_MIN_VALID_IN &&
                        gapIn <= Config::DEFAULT_RESERVOIR_MAX_VALID_IN;

  if (!calValid || !gapValid) {
    validStreak_               = 0;
    reading_.refillValidStreak = 0;
    if (reading_.failStreak < 250) ++reading_.failStreak;

    // Bounded transient tolerance: if we have a recent valid safe reading (<12s old) and fewer than
    // 3 consecutive invalid cycles, retain the last valid reading so pump turbulence/ripples do NOT
    // prematurely abort active irrigation or falsely declare an empty tank!
    const bool hasRecentValid =
        reading_.everValid &&
        !sensorFaultLatched_ &&
        (uint32_t(nowMs - reading_.lastValidSampleMs) <= Config::RESERVOIR_MAX_VALID_AGE_MS);

    if (hasRecentValid && reading_.failStreak < Config::RESERVOIR_FAULT_CONFIRM_SAMPLES) {
      if (emptyLatched_) {
        reading_.waitingForRefill = cfg.autoIrrigationEnabled;
        reading_.sysState         = cfg.autoIrrigationEnabled
                                        ? ReservoirSystemState::WAITING_FOR_REFILL
                                        : ReservoirSystemState::EMPTY;
        serviceEmptyReminderSchedule(nowMs, cfg, events);
        return true;
      }
      return false;
    }

    // Confirmed sensor fault (>=3 consecutive invalid readings or never initialized):
    // Distinguish strictly from EMPTY — NEVER trigger empty-reservoir alerts or reminders!
    sensorFaultLatched_       = true;
    reading_.valid            = false;
    reading_.airGapInches     = NAN;
    reading_.waterLevelPct    = NAN;
    reading_.state            = ReservoirLevelState::SENSOR_FAULT;
    reading_.sysState         = ReservoirSystemState::SENSOR_FAULT;
    reading_.waitingForRefill = false;
    reading_.refillConfirmed  = false;

    if (reading_.failStreak >= Config::RESERVOIR_FAULT_CONFIRM_SAMPLES) {
      const bool cooldownReady = (lastFaultEventMs_ == 0) ||
                                 (uint32_t(nowMs - lastFaultEventMs_) >= 600000UL);
      if (!faultEventSent_ && cooldownReady) {
        faultEventSent_   = true;
        lastFaultEventMs_ = (nowMs == 0) ? 1UL : nowMs;
        buzzer.triggerEventTransition(BuzzerEventId::RESERVOIR_CRITICAL_EMPTY);
        Serial.println(F("[RESERVOIR] SENSOR_FAULT latched (>=3 invalid ultrasonic cycles) — irrigation disabled."));
        events.enqueueEvent("RESERVOIR_SENSOR_FAULT",
                            EventSeverity::CRITICAL,
                            "Reservoir Sensor Unavailable",
                            "Ultrasonic water level sensor is unavailable or out of range. Irrigation is disabled until sensor recovers.");
      }
    }
    return true;
  }

  // Valid physical echo received!
  reading_.failStreak        = 0;
  sensorFaultLatched_        = false;
  if (validStreak_ < 250) ++validStreak_;
  if (validStreak_ >= 2) {
    faultEventSent_ = false;
  }

  reading_.valid             = true;
  reading_.everValid         = true;
  reading_.sampledAtMs       = nowMs;
  reading_.lastValidSampleMs = (nowMs == 0) ? 1UL : nowMs;
  reading_.airGapInches      = gapIn;
  reading_.waterLevelPct     = computeWaterPercent(gapIn, cfg.reservoirFullGapIn, cfg.reservoirEmptyGapIn);

  const float pct = reading_.waterLevelPct;
  const float emptyCutoffPct = fmaxf(cfg.reservoirCriticalPct, Config::DEFAULT_RESERVOIR_EMPTY_PCT);
  const float recoverThresholdPct = fmaxf(cfg.reservoirRecoverPct, emptyCutoffPct + 15.0f);

  // ─── 1. Handle Active Empty / Waiting-for-Refill Episode & Refill Confirmation ─
  if (emptyLatched_) {
    if (pct >= recoverThresholdPct) {
      if (reading_.refillValidStreak < 250) ++reading_.refillValidStreak;
    } else {
      // Partial refill (<30%) or sloshing dip resets consecutive confirmation counter
      reading_.refillValidStreak = 0;
    }

    if (reading_.refillValidStreak >= Config::RESERVOIR_REFILL_CONFIRM_SAMPLES) {
      // CONFIRMED SUFFICIENT REFILL!
      const uint32_t clearedEp  = reading_.emptyEpisodeId;
      emptyLatched_             = false;
      immediateEmptyEventSent_  = false;
      lowEventSent_             = false;
      lowSinceMs_               = 0;
      emptyConfirmStreak_       = 0;
      remindersSentInEpisode_   = 0;
      reading_.emptyDurationSec = 0;
      reading_.waitingForRefill = false;
      reading_.refillConfirmed  = true;
      refillBannerUntilMs_      = nowMs + Config::RESERVOIR_REFILL_BANNER_MS;
      reading_.state            = ReservoirLevelState::NORMAL;
      reading_.sysState         = ReservoirSystemState::REFILL_CONFIRMED;

      savePersistedEmptyState(false, clearedEp);
      buzzer.clearEventLatch(BuzzerEventId::RESERVOIR_CRITICAL_EMPTY);
      buzzer.clearEventLatch(BuzzerEventId::RESERVOIR_LOW);

      // Purge any unsent offline empty/reminder notifications so reconnect never sends stale empty alerts!
      const char* staleTypes[4] = {
          "RESERVOIR_EMPTY",
          "RESERVOIR_CRITICAL",
          "RESERVOIR_REFILL_REMINDER",
          "RESERVOIR_REFILL_REQUIRED"
      };
      events.removePendingByTypes(staleTypes, 4);

      char msg[144];
      char dedupe[56];
      snprintf(dedupe, sizeof(dedupe), "RESERVOIR_REFILLED:ep%lu",
               static_cast<unsigned long>(clearedEp));
      if (otherRestrictionReason && otherRestrictionReason[0] != '\0') {
        snprintf(msg, sizeof(msg),
                 "Water reservoir refilled (%.0f%%), but irrigation remains paused due to %s.",
                 pct, otherRestrictionReason);
      } else {
        snprintf(msg, sizeof(msg),
                 "Water reservoir refilled. Irrigation is available again.");
      }
      Serial.printf("[RESERVOIR] REFILL_CONFIRMED (level=%.1f%% >= %.1f%% for %u samples, ep=%lu)\n",
                    pct, recoverThresholdPct,
                    static_cast<unsigned int>(reading_.refillValidStreak),
                    static_cast<unsigned long>(clearedEp));
      events.enqueueEvent("RESERVOIR_REFILLED",
                          EventSeverity::INFO,
                          "Water Reservoir Refilled",
                          msg,
                          nullptr,
                          pct,
                          dedupe);
      reading_.refillValidStreak = 0;
      return false;
    }

    // Still empty or partially refilled (<30% or <3 consecutive samples): remain safely in waiting/empty state
    reading_.state = (pct <= Config::DEFAULT_RESERVOIR_EMPTY_PCT)
                         ? ReservoirLevelState::EMPTY
                         : ReservoirLevelState::CRITICAL;
    reading_.waitingForRefill = cfg.autoIrrigationEnabled;
    reading_.sysState         = cfg.autoIrrigationEnabled
                                    ? ReservoirSystemState::WAITING_FOR_REFILL
                                    : ReservoirSystemState::EMPTY;
    if (emptyEpisodeStartMs_ != 0) {
      reading_.emptyDurationSec = uint32_t(nowMs - emptyEpisodeStartMs_) / 1000UL;
    }
    serviceEmptyReminderSchedule(nowMs, cfg, events);
    return true;
  }

  // ─── 2. Evaluate Depletion Into Confirmed EMPTY / Unsafe CRITICAL ─────────
  if (gapIn >= cfg.reservoirEmptyGapIn || pct <= emptyCutoffPct) {
    if (emptyConfirmStreak_ < 250) ++emptyConfirmStreak_;

    // Require RESERVOIR_EMPTY_CONFIRM_SAMPLES (2 consecutive 2.5s evaluations) before latching EMPTY
    // so a single transient ultrasonic spike (e.g. 5V rail sag when relay coils energize) NEVER
    // aborts an active irrigation pulse prematurely, while genuine empty tanks still stop within ~2.5-5s.
    if (emptyConfirmStreak_ >= Config::RESERVOIR_EMPTY_CONFIRM_SAMPLES) {
      emptyLatched_              = true;
      reading_.refillValidStreak = 0;
      reading_.refillConfirmed   = false;
      refillBannerUntilMs_       = 0;
      lowSinceMs_                = 0;
      emptyEpisodeStartMs_       = (nowMs == 0) ? 1UL : nowMs;
      lastReminderSentAtMs_      = emptyEpisodeStartMs_;
      remindersSentInEpisode_    = 0;
      reading_.emptyDurationSec  = 0;
      ++reading_.emptyEpisodeId;
      if (reading_.emptyEpisodeId == 0) reading_.emptyEpisodeId = 1;

      if (pct <= Config::DEFAULT_RESERVOIR_EMPTY_PCT) {
        reading_.waterLevelPct = (gapIn >= cfg.reservoirEmptyGapIn) ? 0.0f : pct;
        reading_.state         = ReservoirLevelState::EMPTY;
      } else {
        reading_.state         = ReservoirLevelState::CRITICAL;
      }
      reading_.waitingForRefill = cfg.autoIrrigationEnabled;
      reading_.sysState         = cfg.autoIrrigationEnabled
                                      ? ReservoirSystemState::WAITING_FOR_REFILL
                                      : ReservoirSystemState::EMPTY;

      if (!immediateEmptyEventSent_) {
        immediateEmptyEventSent_ = true;
        savePersistedEmptyState(true, reading_.emptyEpisodeId);
        buzzer.triggerEventTransition(BuzzerEventId::RESERVOIR_CRITICAL_EMPTY);

        char dedupe[56];
        snprintf(dedupe, sizeof(dedupe), "RESERVOIR_EMPTY:ep%lu",
                 static_cast<unsigned long>(reading_.emptyEpisodeId));
        Serial.printf("[RESERVOIR] CONFIRMED EMPTY latched (gap=%.2f in, level=%.1f%%, ep=%lu, autoWait=%s)\n",
                      gapIn, reading_.waterLevelPct,
                      static_cast<unsigned long>(reading_.emptyEpisodeId),
                      cfg.autoIrrigationEnabled ? "YES" : "NO");
        events.enqueueEvent("RESERVOIR_EMPTY",
                            EventSeverity::CRITICAL,
                            "Water Reservoir Empty",
                            "Your water reservoir is empty. Please refill the tank to continue irrigation.",
                            nullptr,
                            reading_.waterLevelPct,
                            dedupe);
      } else {
        savePersistedEmptyState(true, reading_.emptyEpisodeId);
      }
      return true;
    }

    // 1st sample dipping into critical band: clear stale SENSOR_FAULT state if recovering,
    // and keep monitoring closely before latching empty episode.
    if (reading_.state == ReservoirLevelState::SENSOR_FAULT) {
      reading_.state            = ReservoirLevelState::LOW_WATER;
      reading_.sysState         = ReservoirSystemState::LOW_WATER;
      reading_.waitingForRefill = false;
    }
    return false;
  }

  emptyConfirmStreak_ = 0;

  // ─── 3. Evaluate LOW_WATER Warning Band (<= 20%, > 10%) ───────────────────
  if (pct <= cfg.reservoirLowPct) {
    if (lowSinceMs_ == 0) {
      lowSinceMs_ = (nowMs == 0) ? 1UL : nowMs;
    }
    if (uint32_t(nowMs - lowSinceMs_) >= Config::RESERVOIR_LOW_CONFIRM_MS) {
      reading_.state            = ReservoirLevelState::LOW_WATER;
      reading_.sysState         = ReservoirSystemState::LOW_WATER;
      reading_.waitingForRefill = false;
      if (!lowEventSent_) {
        lowEventSent_ = true;
        buzzer.triggerEventTransition(BuzzerEventId::RESERVOIR_LOW);
        char msg[144];
        snprintf(msg, sizeof(msg),
                 "Reservoir water level is low at %.0f%% (air gap %.2f in). Refill the tank soon.",
                 pct, gapIn);
        events.enqueueEvent("RESERVOIR_LOW",
                            EventSeverity::WARNING,
                            "Low Water Level",
                            msg,
                            nullptr,
                            pct);
      }
    } else if (reading_.state == ReservoirLevelState::SENSOR_FAULT) {
      // Recovering from boot/sensor fault into 10-20% band: clear SENSOR_FAULT immediately
      // so pump safety and LCD reflect the valid measurement during 10s LOW confirmation.
      reading_.state            = ReservoirLevelState::NORMAL;
      reading_.sysState         = ReservoirSystemState::NORMAL;
      reading_.waitingForRefill = false;
    }
    return false;
  }

  // Hysteresis for clearing LOW_WATER warning back to NORMAL
  if (reading_.state == ReservoirLevelState::LOW_WATER && pct < recoverThresholdPct) {
    reading_.sysState = ReservoirSystemState::LOW_WATER;
    return false;
  }

  // ─── 4. Healthy Water Available (NORMAL / REFILL_CONFIRMED) ───────────────
  lowSinceMs_               = 0;
  lowEventSent_             = false;
  reading_.waitingForRefill = false;
  reading_.state            = ReservoirLevelState::NORMAL;
  reading_.sysState         = reading_.refillConfirmed
                                  ? ReservoirSystemState::REFILL_CONFIRMED
                                  : ReservoirSystemState::NORMAL;
  buzzer.clearEventLatch(BuzzerEventId::RESERVOIR_LOW);
  buzzer.clearEventLatch(BuzzerEventId::RESERVOIR_CRITICAL_EMPTY);
  return false;
}

void ReservoirManager::serviceEmptyReminderSchedule(uint32_t nowMs,
                                                    const RuntimeConfig& cfg,
                                                    EventNotificationManager& events) {
  if (!emptyLatched_ || sensorFaultLatched_ || emptyEpisodeStartMs_ == 0) {
    return;
  }

  const uint32_t firstIntervalMs =
      (cfg.reservoirFirstReminderMs >= 10000UL) ? cfg.reservoirFirstReminderMs
                                                : Config::RESERVOIR_FIRST_REMINDER_MS;
  const uint32_t repeatIntervalMs =
      (cfg.reservoirRepeatReminderMs >= 10000UL) ? cfg.reservoirRepeatReminderMs
                                                 : Config::RESERVOIR_REPEAT_REMINDER_MS;

  if (remindersSentInEpisode_ == 0) {
    if (uint32_t(nowMs - emptyEpisodeStartMs_) >= firstIntervalMs) {
      remindersSentInEpisode_ = 1;
      lastReminderSentAtMs_   = nowMs;
      gRtcResState.remindersSent = remindersSentInEpisode_;

      char dedupe[56];
      snprintf(dedupe, sizeof(dedupe), "RESERVOIR_REM1H:ep%lu",
               static_cast<unsigned long>(reading_.emptyEpisodeId));
      const char* msg = cfg.autoIrrigationEnabled
          ? "Your water reservoir is still empty. Please refill the tank to restore irrigation. Automatic irrigation is temporarily paused."
          : "Your water reservoir is still empty. Please refill the tank to restore irrigation.";
      Serial.printf("[RESERVOIR] 1-hour empty reminder queued (ep=%lu)\n",
                    static_cast<unsigned long>(reading_.emptyEpisodeId));
      events.enqueueEvent("RESERVOIR_REFILL_REMINDER",
                          EventSeverity::WARNING,
                          "Reservoir Refill Reminder",
                          msg,
                          nullptr,
                          reading_.waterLevelPct,
                          dedupe);
    }
    return;
  }

  if (uint32_t(nowMs - lastReminderSentAtMs_) >= repeatIntervalMs) {
    // Advance directly to `nowMs` so even after multi-hour offline outages only ONE reminder fires!
    ++remindersSentInEpisode_;
    lastReminderSentAtMs_      = nowMs;
    gRtcResState.remindersSent = remindersSentInEpisode_;

    char dedupe[56];
    snprintf(dedupe, sizeof(dedupe), "RESERVOIR_REQ3H:ep%lu_%u",
             static_cast<unsigned long>(reading_.emptyEpisodeId),
             static_cast<unsigned int>(remindersSentInEpisode_));
    Serial.printf("[RESERVOIR] 3-hour repeat refill reminder #%u queued (ep=%lu)\n",
                  static_cast<unsigned int>(remindersSentInEpisode_),
                  static_cast<unsigned long>(reading_.emptyEpisodeId));
    events.enqueueEvent("RESERVOIR_REFILL_REQUIRED",
                        EventSeverity::WARNING,
                        "Water Refill Required",
                        "Your reservoir is still empty. Please refill the water tank.",
                        nullptr,
                        reading_.waterLevelPct,
                        dedupe);
  }
}

bool ReservoirManager::isPumpAllowed(uint32_t nowMs) const {
  if (!reading_.everValid || sensorFaultLatched_ || !reading_.valid) {
    return false;
  }
  if (uint32_t(nowMs - reading_.lastValidSampleMs) > Config::RESERVOIR_MAX_VALID_AGE_MS) {
    return false;
  }
  if (emptyLatched_ ||
      reading_.state == ReservoirLevelState::CRITICAL ||
      reading_.state == ReservoirLevelState::EMPTY ||
      reading_.state == ReservoirLevelState::SENSOR_FAULT) {
    return false;
  }
  return true;
}

const char* ReservoirManager::blockReason(uint32_t nowMs) const {
  if (!reading_.everValid || sensorFaultLatched_ || !reading_.valid ||
      reading_.state == ReservoirLevelState::SENSOR_FAULT) {
    return "Reservoir sensor unavailable";
  }
  if (uint32_t(nowMs - reading_.lastValidSampleMs) > Config::RESERVOIR_MAX_VALID_AGE_MS) {
    return "Reservoir reading stale; waiting for fresh sensor check";
  }
  if (emptyLatched_ ||
      reading_.state == ReservoirLevelState::EMPTY ||
      reading_.state == ReservoirLevelState::CRITICAL) {
    return "Reservoir empty. Refill the water tank to enable irrigation.";
  }
  return "NONE";
}

float ReservoirManager::measureSingleAirGapInches() const {
  digitalWrite(Pins::ULTRASONIC_TRIG, LOW);
  delayMicroseconds(3);
  digitalWrite(Pins::ULTRASONIC_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(Pins::ULTRASONIC_TRIG, LOW);

  const unsigned long durationUs =
      pulseIn(Pins::ULTRASONIC_ECHO, HIGH, Config::ULTRASONIC_ECHO_TIMEOUT_US);

  if (durationUs == 0) {
    return NAN;
  }

  return (static_cast<float>(durationUs) * 0.01715f) / 2.54f;
}

float ReservoirManager::measureMedianAirGapInches() const {
  float validSamples[PING_RING_SIZE];
  int   validCount = 0;
  const uint32_t nowMs = millis();

  for (uint8_t i = 0; i < PING_RING_SIZE; ++i) {
    if (pingTsMs_[i] == 0 || uint32_t(nowMs - pingTsMs_[i]) > Config::RESERVOIR_MAX_VALID_AGE_MS) {
      continue;
    }
    const float sample = pingRing_[i];
    if (isfinite(sample) &&
        sample >= Config::DEFAULT_RESERVOIR_MIN_VALID_IN &&
        sample <= Config::DEFAULT_RESERVOIR_MAX_VALID_IN) {
      validSamples[validCount++] = sample;
    }
  }

  if (validCount < 3) {
    return NAN;
  }

  for (int i = 0; i < validCount - 1; ++i) {
    for (int j = i + 1; j < validCount; ++j) {
      if (validSamples[j] < validSamples[i]) {
        const float tmp = validSamples[i];
        validSamples[i] = validSamples[j];
        validSamples[j] = tmp;
      }
    }
  }
  return validSamples[validCount / 2];
}

float ReservoirManager::computeWaterPercent(float gapIn,
                                            float fullGapIn,
                                            float emptyGapIn) const {
  if (!isfinite(gapIn) || !isfinite(fullGapIn) || !isfinite(emptyGapIn) ||
      emptyGapIn <= fullGapIn) {
    return NAN;
  }
  const float pct = 100.0f * (emptyGapIn - gapIn) / (emptyGapIn - fullGapIn);
  return constrain(pct, 0.0f, 100.0f);
}
