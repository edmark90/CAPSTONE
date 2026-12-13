#include "IrrigationController.h"
#include <esp_attr.h>
#include <esp_system.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <sys/time.h>

namespace {
constexpr const char* CMD_DEDUPE_NVS_NS = "spc_cmds";
constexpr uint32_t    IRR_RTC_MAGIC     = 0x49525234UL;

struct RtcActiveWateringBreadcrumb {
  uint32_t magic;
  bool     wasActive;
  bool     wasManual;
  uint8_t  zoneIdx;
  uint8_t  consecutiveResetCount;
  bool     unknownSoaksAtBoot;
  // Zero means idle. One retains a known soak whose epoch clock was unavailable.
  uint64_t soakUntilEpochMs[3];
};

RTC_NOINIT_ATTR RtcActiveWateringBreadcrumb gRtcIrrBreadcrumb;

uint64_t currentWallClockEpochMs(uint32_t nowMs, uint64_t fallbackEpochMs) {
  (void)nowMs;
  struct timeval wallTime;
  gettimeofday(&wallTime, nullptr);
  if (wallTime.tv_sec > 1700000000L) {
    return static_cast<uint64_t>(wallTime.tv_sec) * 1000ULL + wallTime.tv_usec / 1000ULL;
  }
  if (fallbackEpochMs > 1700000000000ULL) {
    return fallbackEpochMs;
  }
  return 0ULL;
}

uint16_t computePhMinuteOfDay(uint64_t epochMs) {
  if (epochMs < 1700000000000ULL) {
    return 0;
  }
  time_t phSec = static_cast<time_t>(epochMs / 1000ULL) + Config::PHILIPPINES_UTC_OFFSET_SEC;
  struct tm tmPh;
  memset(&tmPh, 0, sizeof(tmPh));
  if (gmtime_r(&phSec, &tmPh) == nullptr) {
    return 0;
  }
  return static_cast<uint16_t>(tmPh.tm_hour * 60 + tmPh.tm_min);
}
}  // namespace

void IrrigationController::begin(RelayController* relays,
                                 SoilMoistureManager* soil,
                                 ReservoirManager* reservoir,
                                 RainWeatherManager* rainWeather,
                                 BuzzerManager* buzzer,
                                 EventNotificationManager* events,
                                 OwnershipState bootOwnership) {
  relays_      = relays;
  soil_        = soil;
  reservoir_   = reservoir;
  rainWeather_ = rainWeather;
  buzzer_      = buzzer;
  events_      = events;

  if (relays_) {
    relays_->emergencyAllOff();
  }
  const uint32_t nowMs = millis();
  const bool retained = esp_reset_reason() != ESP_RST_POWERON &&
                        gRtcIrrBreadcrumb.magic == IRR_RTC_MAGIC;
  checkRtcInterruptedBreadcrumb();
  unknownSoaksAtBoot_ = bootOwnership == OwnershipState::OWNED &&
                        (!retained || gRtcIrrBreadcrumb.unknownSoaksAtBoot);
  gRtcIrrBreadcrumb.unknownSoaksAtBoot = unknownSoaksAtBoot_;
  if (!retained) {
    memset(gRtcIrrBreadcrumb.soakUntilEpochMs, 0, sizeof(gRtcIrrBreadcrumb.soakUntilEpochMs));
  } else {
    const uint64_t epochNow = currentWallClockEpochMs(nowMs, 0);
    for (uint8_t i = 0; i < 3; ++i) {
      const uint64_t deadline = gRtcIrrBreadcrumb.soakUntilEpochMs[i];
      if (deadline == 0) continue;
      if (deadline == 1 || epochNow == 0) {
        startZoneSoak(static_cast<CropZoneId>(i), nowMs);
      } else if (deadline > epochNow) {
        zoneSoakStartMs_[i] = nowMs;
        const uint64_t remaining = deadline - epochNow;
        zoneSoakDurationMs_[i] = remaining < Config::ZONE_SOAK_MS
            ? static_cast<uint32_t>(remaining) : Config::ZONE_SOAK_MS;
      } else {
        gRtcIrrBreadcrumb.soakUntilEpochMs[i] = 0;
      }
    }
  }
  if (bootInterruptedWatering_) {
    startZoneSoak(bootInterruptedZone_, nowMs);
  }
  updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
  loadProcessedCommandsFromNvs();
  state_            = (faultLockoutLatched_ || emergencyStopLatched_) ? IrrigationState::FAULT_LOCKOUT : IrrigationState::SELF_TEST;
  stateEnteredAtMs_ = millis();
}

void IrrigationController::updateRtcActiveBreadcrumb(bool active,
                                                     CropZoneId zone,
                                                     bool isManual) {
  gRtcIrrBreadcrumb.magic     = IRR_RTC_MAGIC;
  gRtcIrrBreadcrumb.wasActive = active;
  gRtcIrrBreadcrumb.wasManual = isManual;
  gRtcIrrBreadcrumb.zoneIdx   = static_cast<uint8_t>(zone);
}

void IrrigationController::setNetworkOnline(bool online) {
  if (!online && networkOnline_ && activeRunIsManual_ && !pumpRanThisCycle_ && isIrrigationCycleActive()) {
    beginSafeAbortStopSequence(millis(), "IRRIGATION_ABORTED", "Connection lost before pump start; send a fresh request");
  }
  if (online && (!networkOnline_ || networkReadySinceEpochMs_ == 0)) {
    networkReadySinceEpochMs_ = currentWallClockEpochMs(millis(), latestKnownEpochMs_);
  }
  networkOnline_ = online;
}

void IrrigationController::checkRtcInterruptedBreadcrumb() {
  const esp_reset_reason_t rst = esp_reset_reason();
  if (rst == ESP_RST_POWERON || gRtcIrrBreadcrumb.magic != IRR_RTC_MAGIC) {
    gRtcIrrBreadcrumb.consecutiveResetCount = 0;
    return;
  }
  if (gRtcIrrBreadcrumb.wasActive) {
    bootInterruptedWatering_ = true;
    bootInterruptedZone_ =
        (gRtcIrrBreadcrumb.zoneIdx < 3) ? static_cast<CropZoneId>(gRtcIrrBreadcrumb.zoneIdx)
                                        : CropZoneId::NONE;
    if (gRtcIrrBreadcrumb.consecutiveResetCount < 10) {
      ++gRtcIrrBreadcrumb.consecutiveResetCount;
    }
    snprintf(lastAbortReason_, sizeof(lastAbortReason_),
             "Power reset (code %d) during %s watering — check 5V supply",
             static_cast<int>(rst),
             gRtcIrrBreadcrumb.wasManual ? "manual" : "auto");
    Serial.printf("[IRRIG-DIAG] WARNING: Previous %s watering on %s was interrupted by MCU reset (reason code=%d, streak=%u)!\n",
                  gRtcIrrBreadcrumb.wasManual ? "MANUAL" : "AUTO",
                  cropZoneDisplayName(bootInterruptedZone_),
                  static_cast<int>(rst),
                  static_cast<unsigned int>(gRtcIrrBreadcrumb.consecutiveResetCount));
    // Repeated consecutive brownout/watchdog resets during watering indicate a collapsing 5V rail:
    // latch fault lockout after >=3 consecutive interrupted runs so relays cannot chatter indefinitely.
    if (gRtcIrrBreadcrumb.consecutiveResetCount >= 3) {
      faultLockoutLatched_ = true;
      Serial.println(F("[IRRIG-DIAG] CRITICAL: >=3 consecutive MCU resets during watering — latching FAULT_LOCKOUT. Use dedicated 5V supply for relay board!"));
    }
  } else {
    gRtcIrrBreadcrumb.consecutiveResetCount = 0;
  }
}

const char* IrrigationController::nonReservoirRestrictionReason(
    const RuntimeConfig& cfg,
    OwnershipState ownershipState) const {
  if (ownershipState != OwnershipState::OWNED) {
    return "unclaimed device state";
  }
  if (emergencyStopLatched_ || faultLockoutLatched_) {
    return "active emergency stop or fault lockout";
  }
  if (!cfg.physicalLoadsEnabled) {
    return "watering output disabled in settings";
  }
  if (rainWeather_ && rainWeather_->isIrrigationSuspendedByRain(cfg)) {
    return "active rain suspension";
  }
  return nullptr;
}

bool IrrigationController::areAllSafetyConditionsClear(
    uint32_t nowMs,
    const RuntimeConfig& cfg,
    OwnershipState ownershipState) const {
  if (nonReservoirRestrictionReason(cfg, ownershipState) != nullptr) {
    return false;
  }
  if (!reservoir_ || !reservoir_->isPumpAllowed(nowMs)) {
    return false;
  }
  return true;
}

IrrigationState IrrigationController::determineIdleOrRestrictedState(
    uint32_t nowMs,
    const RuntimeConfig& cfg,
    OwnershipState ownershipState) const {
  (void)nowMs;
  if (emergencyStopLatched_ || faultLockoutLatched_) {
    return IrrigationState::FAULT_LOCKOUT;
  }
  if (ownershipState != OwnershipState::OWNED) {
    return IrrigationState::IDLE_MONITORING;
  }
  if (rainWeather_ && rainWeather_->isIrrigationSuspendedByRain(cfg)) {
    return IrrigationState::SUSPENDED_RAIN;
  }
  if (reservoir_ && reservoir_->isConfirmedEmpty() && cfg.autoIrrigationEnabled) {
    return IrrigationState::WAITING_FOR_REFILL;
  }
  return IrrigationState::IDLE_MONITORING;
}

void IrrigationController::serviceSafetyInterlocks(uint32_t nowMs,
                                                   const RuntimeConfig& cfg,
                                                   OwnershipState ownershipState) {
  if (!relays_) return;

  // 1. Hardware consistency check (never >1 valve open, never pump ON without valve)
  if (!relays_->verifyHardwareConsistency()) {
    faultLockoutLatched_ = true;
    abortActiveCycleHard(nowMs, "POWER_OR_RELAY_FAULT", "Relay state consistency check failed");
    if (buzzer_) buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
    return;
  }

  // 2. Unclaimed / Reset-pending: immediate hard OFF
  if (ownershipState != OwnershipState::OWNED) {
    if (relays_->isPumpOn() || relays_->activeValveZone() != CropZoneId::NONE) {
      abortActiveCycleHard(nowMs, "IRRIGATION_ABORTED", "Device unclaimed or reset pending");
    }
    return;
  }

  // 3. Emergency stop or fault lockout: immediate hard OFF
  const bool completingUserStop = emergencyStopLatched_ && stoppingDueToAbort_ &&
      (state_ == IrrigationState::PUMP_STOPPING || state_ == IrrigationState::CLOSING_VALVE);
  if (faultLockoutLatched_ || (emergencyStopLatched_ && !completingUserStop)) {
    relays_->emergencyAllOff("serviceSafetyInterlocks:estopOrFault");
    updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
    state_ = IrrigationState::FAULT_LOCKOUT;
    return;
  }

  // 4. Physical loads disabled in settings while active
  if (!cfg.physicalLoadsEnabled &&
      (state_ == IrrigationState::QUEUED ||
       state_ == IrrigationState::OPENING_SELECTED_VALVE ||
       state_ == IrrigationState::PUMP_WATERING)) {
    Serial.printf("[IRRIG-DIAG] PREMATURE_STOP caller=serviceSafetyInterlocks reason='physicalLoadsEnabled=false' state=%s\n",
                  irrigationStateString(state_));
    beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", "Watering output disabled in settings");
    return;
  }

  const bool isStartingOrWatering =
      (state_ == IrrigationState::QUEUED ||
       state_ == IrrigationState::OPENING_SELECTED_VALVE ||
       state_ == IrrigationState::PUMP_WATERING);

  if (!isStartingOrWatering) return;

  if (!activeRunIsManual_ && !cfg.autoIrrigationEnabled) {
    beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", "Automatic irrigation disabled");
    return;
  }

  if (activeRunIsManual_ && !pumpRanThisCycle_ &&
      (!networkOnline_ || currentWallClockEpochMs(nowMs, latestKnownEpochMs_) >= activeCommandExpiresAtMs_)) {
    beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", "Connection lost or command expired before pump start");
    return;
  }

  // 5. Reservoir protection applies to BOTH manual AND automatic irrigation!
  //    Uses safe shutdown sequence (Pump OFF -> 250ms pressure relief -> Valve OFF).
  if (!reservoir_ || !reservoir_->isPumpAllowed(nowMs)) {
    const char* reason = reservoir_ ? reservoir_->blockReason(nowMs) : "Reservoir sensor unavailable";
    Serial.printf("[IRRIG-DIAG] PREMATURE_STOP caller=serviceSafetyInterlocks reason='reservoir:%s' resPct=%.1f resSys=%s state=%s\n",
                  reason,
                  reservoir_ ? reservoir_->reading().waterLevelPct : NAN,
                  reservoir_ ? reservoirSysStateString(reservoir_->reading().sysState) : "NULL",
                  irrigationStateString(state_));
    beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", reason);
    return;
  }

  // 6. Confirmed rain suspension applies to BOTH manual AND automatic irrigation!
  if (rainWeather_ && rainWeather_->isIrrigationSuspendedByRain(cfg)) {
    Serial.printf("[IRRIG-DIAG] PREMATURE_STOP caller=serviceSafetyInterlocks reason='rainSuspension' rainState=%s state=%s\n",
                  rainIntegrationStateString(rainWeather_->rainStatus().integrationState),
                  irrigationStateString(state_));
    beginSafeAbortStopSequence(nowMs,
                               "IRRIGATION_ABORTED",
                               "Rain confirmed. Irrigation has been temporarily suspended.");
    return;
  }

  // 7. Hard maximum pump runtime guard (25ms check)
  if (state_ == IrrigationState::PUMP_WATERING) {
    if (relays_->timedPumpStopped()) {
      beginNormalStopSequence(relays_->timedPumpStoppedAtMs(), "Watering duration completed");
      return;
    }
    const uint32_t curMs = millis();
    const uint32_t pumpElapsed = uint32_t(curMs - pumpStartedAtMs_);
    if (pumpElapsed > Config::GLOBAL_HARD_MAX_PUMP_ON_MS ||
        pumpElapsed > currentTargetDurationMs_ + Config::PUMP_RUNTIME_GRACE_MS) {
      Serial.printf("[IRRIG-DIAG] HARD_LIMIT_ABORT caller=serviceSafetyInterlocks elapsed=%lu ms maxZone=%lu ms target=%lu ms\n",
                    static_cast<unsigned long>(pumpElapsed),
                    static_cast<unsigned long>(currentTargetDurationMs_ + Config::PUMP_RUNTIME_GRACE_MS),
                    static_cast<unsigned long>(currentTargetDurationMs_));
      faultLockoutLatched_ = true;
      abortActiveCycleHard(curMs, "POWER_OR_RELAY_FAULT", "Maximum pump runtime safety limit exceeded");
      if (buzzer_) buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
      return;
    }
  }
}

void IrrigationController::advanceStateMachine(uint32_t nowMs,
                                               const RuntimeConfig& cfg,
                                               OwnershipState ownershipState) {
  if (!relays_ || !soil_ || !reservoir_ || !rainWeather_) return;

  for (uint8_t i = 0; i < 3; ++i) {
    if (zoneSoakDurationMs_[i] &&
        zoneSoakRemainingMs(static_cast<CropZoneId>(i), nowMs) == 0) {
      zoneSoakDurationMs_[i] = 0;
      gRtcIrrBreadcrumb.soakUntilEpochMs[i] = 0;
    }
  }
  // After power loss, the box cannot know which crops were still soaking.
  if (unknownSoaksAtBoot_ && nowMs >= Config::ZONE_SOAK_MS) {
    unknownSoaksAtBoot_ = false;
    gRtcIrrBreadcrumb.unknownSoaksAtBoot = false;
  }

  const bool completingUserStop = emergencyStopLatched_ && stoppingDueToAbort_ &&
      (state_ == IrrigationState::PUMP_STOPPING || state_ == IrrigationState::CLOSING_VALVE);
  if (faultLockoutLatched_ || (emergencyStopLatched_ && !completingUserStop)) {
    relays_->emergencyAllOff();
    updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
    state_ = IrrigationState::FAULT_LOCKOUT;
    return;
  }

  if (ownershipState != OwnershipState::OWNED) {
    relays_->emergencyAllOff();
    updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
    state_ = IrrigationState::IDLE_MONITORING;
    return;
  }

  switch (state_) {
    case IrrigationState::BOOT_SAFE:
    case IrrigationState::SELF_TEST: {
      relays_->emergencyAllOff();
      if (uint32_t(nowMs - stateEnteredAtMs_) >= 3500UL) {
        state_            = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
        stateEnteredAtMs_ = nowMs;
        Serial.printf("[IRRIG] Self-test complete -> initial state=%s\n",
                      irrigationStateString(state_));
        if (events_) {
          events_->enqueueEvent("DEVICE_READY",
                                EventSeverity::INFO,
                                "Smart Plant Care Ready",
                                "Sensor self-test completed; all valves and pump in safe OFF state.");
        }
      }
      break;
    }

    case IrrigationState::SUSPENDED_RAIN: {
      relays_->emergencyAllOff();
      // Remain suspended as long as outdoor rain suspension is latched.
      if (!rainWeather_->isIrrigationSuspendedByRain(cfg)) {
        // Combined-restriction check: if reservoir is empty & auto enabled, transition to WAITING_FOR_REFILL!
        state_            = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
        stateEnteredAtMs_ = nowMs;
        Serial.printf("[IRRIG] Rain suspension cleared -> transitioning to %s\n",
                      irrigationStateString(state_));
      }
      break;
    }

    case IrrigationState::WAITING_FOR_REFILL: {
      relays_->emergencyAllOff();
      // Rain suspension takes display priority if rain starts while waiting for refill
      if (rainWeather_->isIrrigationSuspendedByRain(cfg)) {
        state_            = IrrigationState::SUSPENDED_RAIN;
        stateEnteredAtMs_ = nowMs;
        break;
      }
      // Exit WAITING_FOR_REFILL once reservoir is confirmed refilled (or if user disabled auto mode)
      if (!cfg.autoIrrigationEnabled || !reservoir_->isConfirmedEmpty()) {
        state_            = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
        stateEnteredAtMs_ = nowMs;
        Serial.printf("[IRRIG] Exited WAITING_FOR_REFILL -> state=%s (autoEnabled=%s, pumpAllowed=%s)\n",
                      irrigationStateString(state_),
                      cfg.autoIrrigationEnabled ? "YES" : "NO",
                      reservoir_->isPumpAllowed(nowMs) ? "YES" : "NO");
      }
      break;
    }

    case IrrigationState::IDLE_MONITORING: {
      const IrrigationState restrictedState =
          determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
      if (restrictedState != IrrigationState::IDLE_MONITORING) {
        state_            = restrictedState;
        stateEnteredAtMs_ = nowMs;
        Serial.printf("[IRRIG] Entering restricted state=%s\n", irrigationStateString(state_));
        break;
      }

      if (!cfg.autoIrrigationEnabled || unknownSoaksAtBoot_ ||
          uint32_t(nowMs - lastActuatorOffAtMs_) < CommandProtocol::MIN_RELAY_REST_MS) {
        break;
      }

      char rejectReason[80] = {0};
      if (!isGlobalSafetyOk(nowMs, cfg, ownershipState, false, rejectReason, sizeof(rejectReason))) {
        break;
      }

      const CropZoneId nextCrop = selectNextEligibleZoneRoundRobin(nowMs, cfg);
      if (nextCrop != CropZoneId::NONE) {
        activeZone_              = nextCrop;
        activeRunIsManual_       = false;
        stoppingDueToAbort_      = false;
        activeCommandId_[0]      = '\0';
        const uint8_t zIdx       = static_cast<uint8_t>(nextCrop);
        const uint32_t maxMs     = constrain(cfg.zones[zIdx].maxPumpOnMs,
                                             Config::MIN_VALID_PULSE_MS,
                                             Config::DEFAULT_MAX_ZONE_PUMP_ON_MS);
        currentTargetDurationMs_ = constrain(cfg.zones[zIdx].pulseDurationMs,
                                             Config::MIN_VALID_PULSE_MS,
                                             maxMs);
        state_                   = IrrigationState::QUEUED;
        stateEnteredAtMs_        = nowMs;

        const SoilZoneStatus& zs = soil_->zoneStatus(nextCrop);
        Serial.printf("[IRRIG] AUTO QUEUED: plant=%s soil=%.1f%% (start<=%.1f%%, stop>=%.1f%%) tank=%.1f%% pulse=%lu ms\n",
                      cropZoneDisplayName(nextCrop),
                      zs.moisturePct,
                      cfg.zones[zIdx].startThresholdPct,
                      cfg.zones[zIdx].stopThresholdPct,
                      reservoir_->reading().waterLevelPct,
                      static_cast<unsigned long>(currentTargetDurationMs_));
      }
      break;
    }

    case IrrigationState::QUEUED: {
      char rejectReason[80] = {0};
      if (!isGlobalSafetyOk(nowMs, cfg, ownershipState, activeRunIsManual_,
                            rejectReason, sizeof(rejectReason))) {
        abortActiveCycleHard(nowMs, "IRRIGATION_ABORTED", rejectReason);
        break;
      }

      // STEP 1: Ensure all relays OFF, reset per-cycle pump flags, then open ONLY the selected crop solenoid valve.
      // Valve stays open alone for Config::VALVE_OPEN_SETTLE_MS (1,000 ms) BEFORE starting the water pump!
      pumpRanThisCycle_ = false;
      pumpStopRecorded_ = false;
      pumpStartedAtMs_  = 0;
      pumpStoppedAtMs_  = 0;
      relays_->emergencyAllOff("advanceStateMachine:QUEUED:preOpen");
      updateRtcActiveBreadcrumb(true, activeZone_, activeRunIsManual_);
      if (!relays_->openSingleValve(activeZone_, "advanceStateMachine:QUEUED")) {
        faultLockoutLatched_ = true;
        abortActiveCycleHard(nowMs, "POWER_OR_RELAY_FAULT", "Failed to open selected crop valve");
        break;
      }
      state_            = IrrigationState::OPENING_SELECTED_VALVE;
      stateEnteredAtMs_ = millis();

      // Play start confirmation beep now (t=0s, single relay energized) instead of at t=1.0s when
      // the pump relay energizes, avoiding stacked 5V inrush current spikes!
      if (buzzer_) {
        buzzer_->clearEventLatch(BuzzerEventId::IRRIGATION_START);
        buzzer_->triggerEventTransition(BuzzerEventId::IRRIGATION_START);
      }

      Serial.printf("[IRRIG-DIAG] VALVE_PREOPEN_START t=%lu ms mode=%s plant=%s cmdId=%s preOpen=%lu ms pumpTarget=%lu ms\n",
                    static_cast<unsigned long>(stateEnteredAtMs_),
                    activeRunIsManual_ ? "MANUAL" : "AUTO",
                    cropZoneDisplayName(activeZone_),
                    activeRunIsManual_ ? activeCommandId_ : "AUTO",
                    static_cast<unsigned long>(Config::VALVE_OPEN_SETTLE_MS),
                    static_cast<unsigned long>(currentTargetDurationMs_));
      break;
    }

    case IrrigationState::OPENING_SELECTED_VALVE: {
      const uint32_t curMs = millis();
      const uint32_t waitedMs =
          (static_cast<int32_t>(curMs - stateEnteredAtMs_) > 0)
              ? uint32_t(curMs - stateEnteredAtMs_)
              : 0UL;
      // STEP 2: Wait full nonblocking 1,000 ms (1s) solenoid valve pre-open BEFORE starting water pump
      if (waitedMs < Config::VALVE_OPEN_SETTLE_MS) {
        break;
      }

      char rejectReason[80] = {0};
      if (!isGlobalSafetyOk(curMs, cfg, ownershipState, activeRunIsManual_,
                            rejectReason, sizeof(rejectReason))) {
        beginSafeAbortStopSequence(curMs, "IRRIGATION_ABORTED", rejectReason);
        break;
      }

      // STEP 3: Activate shared water pump (solenoid valve has been open for >=1,000 ms)
      if (!relays_->startTimedPump(currentTargetDurationMs_, "advanceStateMachine:OPENING_SELECTED_VALVE")) {
        faultLockoutLatched_ = true;
        abortActiveCycleHard(curMs, "POWER_OR_RELAY_FAULT", "Pump refused to start safely");
        break;
      }

      const uint32_t pumpOnMs = relays_->lastPumpOnAtMs();
      pumpStartedAtMs_     = pumpOnMs;
      pumpStoppedAtMs_     = 0;
      pumpStopRecorded_    = false;
      lastProgressLogAtMs_ = pumpOnMs;
      pumpStartedEpochMs_  = currentWallClockEpochMs(pumpOnMs, latestKnownEpochMs_);
      pumpRanThisCycle_    = true;
      {
        const SoilZoneStatus& startZs = soil_->zoneStatus(activeZone_);
        pumpStartMoisturePct_ = (startZs.valid && isfinite(startZs.moisturePct))
                                    ? startZs.moisturePct
                                    : NAN;
      }
      state_            = IrrigationState::PUMP_WATERING;
      stateEnteredAtMs_ = pumpOnMs;

      Serial.printf("[IRRIG-DIAG] PUMP_START t=%lu ms (after %lu ms valve pre-open) mode=%s plant=%s cmdId=%s target=%lu ms soil=%.1f%% tank=%.1f%%(%.2fin) rain=%s\n",
                    static_cast<unsigned long>(pumpOnMs),
                    static_cast<unsigned long>(waitedMs),
                    activeRunIsManual_ ? "MANUAL" : "AUTO",
                    cropZoneDisplayName(activeZone_),
                    activeRunIsManual_ ? activeCommandId_ : "AUTO",
                    static_cast<unsigned long>(currentTargetDurationMs_),
                    pumpStartMoisturePct_,
                    reservoir_->reading().waterLevelPct,
                    reservoir_->reading().airGapInches,
                    rainIntegrationStateString(rainWeather_->rainStatus().integrationState));

      if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
        queueCommandReport(activeCommandId_, "RUNNING", "Watering in progress");
      }

      if (events_) {
        char msg[144];
        snprintf(msg, sizeof(msg), "Started %s watering for %s (%lu s pulse).",
                 activeRunIsManual_ ? "manual" : "automatic",
                 cropZoneTitleName(activeZone_),
                 static_cast<unsigned long>(currentTargetDurationMs_ / 1000UL));
        events_->enqueueEvent("IRRIGATION_STARTED",
                              EventSeverity::INFO,
                              "Irrigation Started",
                              msg,
                              cropZoneSlug(activeZone_),
                              static_cast<float>(currentTargetDurationMs_ / 1000UL));
      }
      break;
    }

    case IrrigationState::PUMP_WATERING: {
      if (relays_->timedPumpStopped()) {
        beginNormalStopSequence(relays_->timedPumpStoppedAtMs(), "Watering duration completed");
        break;
      }
      const uint32_t curMs     = millis();
      const uint32_t elapsedMs = uint32_t(curMs - pumpStartedAtMs_);
      const uint8_t  zIdx      = static_cast<uint8_t>(activeZone_);
      const SoilZoneStatus& zs = soil_->zoneStatus(activeZone_);

      // Periodic 1s serial telemetry trace during active watering
      if (uint32_t(curMs - lastProgressLogAtMs_) >= 1000UL) {
        lastProgressLogAtMs_ = curMs;
        Serial.printf("[IRRIG-DIAG] RUNNING t=%lu ms mode=%s plant=%s elapsed=%lu/%lu ms soil=%.1f%%(raw=%d) tank=%.1f%% rain=%s\n",
                      static_cast<unsigned long>(curMs),
                      activeRunIsManual_ ? "MANUAL" : "AUTO",
                      cropZoneDisplayName(activeZone_),
                      static_cast<unsigned long>(elapsedMs),
                      static_cast<unsigned long>(currentTargetDurationMs_),
                      zs.moisturePct,
                      zs.rawAdc,
                      reservoir_->reading().waterLevelPct,
                      rainIntegrationStateString(rainWeather_->rainStatus().integrationState));
      }

      // Automatic run early stop ONLY after >= 2 consecutive valid soil samples >= stopThresholdPct
      if (!activeRunIsManual_ &&
          elapsedMs >= Config::MIN_VALID_PULSE_MS &&
          zs.valid &&
          zs.aboveStopStreak >= Config::SOIL_STOP_CONFIRM_SAMPLES &&
          zs.moisturePct >= cfg.zones[zIdx].stopThresholdPct) {
        Serial.printf("[IRRIG-DIAG] AUTO_EARLY_STOP t=%lu ms elapsed=%lu/%lu ms soil=%.1f%%>=%.1f%% streak=%u\n",
                      static_cast<unsigned long>(curMs),
                      static_cast<unsigned long>(elapsedMs),
                      static_cast<unsigned long>(currentTargetDurationMs_),
                      zs.moisturePct,
                      cfg.zones[zIdx].stopThresholdPct,
                      static_cast<unsigned int>(zs.aboveStopStreak));
        beginNormalStopSequence(curMs, "Target soil moisture reached");
        break;
      }

      // Configured pulse duration reached (measured strictly from actual hardware pump activation)
      if (elapsedMs >= currentTargetDurationMs_) {
        beginNormalStopSequence(
            curMs,
            activeRunIsManual_ ? "Manual watering duration completed"
                               : "Scheduled watering pulse completed");
      }
      break;
    }

    case IrrigationState::PUMP_STOPPING: {
      const uint32_t curMs = millis();
      // STEP 4: Pump is already OFF; wait 250ms pressure relief before closing solenoid valve
      if (uint32_t(curMs - stateEnteredAtMs_) >= Config::PUMP_STOP_SETTLE_MS) {
        relays_->closeAllValves("advanceStateMachine:PUMP_STOPPING");
        lastActuatorOffAtMs_ = curMs;
        state_            = IrrigationState::CLOSING_VALVE;
        stateEnteredAtMs_ = curMs;
      }
      break;
    }

    case IrrigationState::CLOSING_VALVE: {
      // STEP 5: Valve closed -> finalize either normal completion OR safe restriction abort
      // Rollover-safe duration using pumpStopRecorded_ flag and signed delta guard (no underflow!)
      const uint32_t stopRefMs = pumpStopRecorded_ ? pumpStoppedAtMs_ : millis();
      const int32_t  signedDur = static_cast<int32_t>(stopRefMs - pumpStartedAtMs_);
      const uint32_t actualDurationMs =
          (pumpRanThisCycle_ && signedDur > 0) ? static_cast<uint32_t>(signedDur) : 0UL;
      pumpStopRecorded_ = false;
      if (pumpRanThisCycle_) startZoneSoak(activeZone_, nowMs);
      updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
      gRtcIrrBreadcrumb.consecutiveResetCount = 0;

      if (stoppingDueToAbort_) {
        Serial.printf("[IRRIG] SAFE ABORT COMPLETE: mode=%s plant=%s cmdId=%s ran=%lu ms reason='%s'\n",
                      activeRunIsManual_ ? "MANUAL" : "AUTO",
                      cropZoneDisplayName(activeZone_),
                      activeRunIsManual_ ? activeCommandId_ : "AUTO",
                      static_cast<unsigned long>(actualDurationMs),
                      lastAbortReason_);

        if (pumpRanThisCycle_ && activeZone_ != CropZoneId::NONE) {
          enqueueIrrigationHistory(nowMs, activeZone_, activeRunIsManual_, false,
                                   lastAbortReason_, actualDurationMs);
          pumpRanThisCycle_ = false;
        }
        if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
          queueCommandReport(activeCommandId_,
                             strcmp(lastAbortReason_, "Stopped by user command") == 0 ? "CANCELLED" : "FAILED",
                             lastAbortReason_);
        }
        if (events_ && activeZone_ != CropZoneId::NONE) {
          char msg[144];
          snprintf(msg, sizeof(msg), "Stopped %s irrigation: %s",
                   cropZoneTitleName(activeZone_), lastAbortReason_);
          events_->enqueueEvent(
              pendingAbortEventType_[0] != '\0' ? pendingAbortEventType_ : "IRRIGATION_ABORTED",
              EventSeverity::WARNING,
              "Irrigation Stopped",
              msg,
              cropZoneSlug(activeZone_));
        }

        stoppingDueToAbort_       = false;
        pendingAbortEventType_[0] = '\0';
        activeZone_               = CropZoneId::NONE;
        activeRunIsManual_        = false;
        activeCommandId_[0]       = '\0';
        state_                    = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
        stateEnteredAtMs_         = nowMs;
        break;
      }

      Serial.printf("[IRRIG] COMPLETED %s: plant=%s cmdId=%s elapsed=%lu ms reason='%s' -> crop soak\n",
                    activeRunIsManual_ ? "MANUAL" : "AUTO",
                    cropZoneDisplayName(activeZone_),
                    activeRunIsManual_ ? activeCommandId_ : "AUTO",
                    static_cast<unsigned long>(actualDurationMs),
                    lastAbortReason_);

      if (pumpRanThisCycle_ && activeZone_ != CropZoneId::NONE) {
        enqueueIrrigationHistory(nowMs,
                                 activeZone_,
                                 activeRunIsManual_,
                                 true,
                                 lastAbortReason_,
                                 actualDurationMs);
        pumpRanThisCycle_ = false;
      }

      if (buzzer_) {
        buzzer_->clearEventLatch(BuzzerEventId::IRRIGATION_DONE);
        buzzer_->triggerEventTransition(BuzzerEventId::IRRIGATION_DONE);
      }

      if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
        queueCommandReport(activeCommandId_, "COMPLETED", "Manual watering pulse completed");
      }

      if (events_) {
        char msg[144];
        snprintf(msg, sizeof(msg),
                 "Completed %lu s %s watering for %s. Absorbing moisture before recheck.",
                 static_cast<unsigned long>((actualDurationMs + 500UL) / 1000UL),
                 activeRunIsManual_ ? "manual" : "automatic",
                 cropZoneTitleName(activeZone_));
        events_->enqueueEvent("IRRIGATION_COMPLETED",
                              EventSeverity::INFO,
                              "Irrigation Completed",
                              msg,
                              cropZoneSlug(activeZone_));
      }

      activeZone_        = CropZoneId::NONE;
      activeRunIsManual_ = false;
      activeCommandId_[0] = '\0';
      state_            = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
      stateEnteredAtMs_ = nowMs;
      break;
    }

    case IrrigationState::FAULT_LOCKOUT:
    default:
      relays_->emergencyAllOff();
      updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
      break;
  }
}

void IrrigationController::handleCommand(const CommandRequest& cmd,
                                         uint32_t nowMs,
                                         uint64_t currentEpochMs,
                                         uint32_t currentOwnershipEpoch,
                                         const RuntimeConfig& cfg,
                                         OwnershipState ownershipState) {
  if (!cmd.valid || cmd.commandId[0] == '\0') return;
  ownershipEpoch_ = currentOwnershipEpoch;

  if (currentEpochMs > 1700000000000ULL) {
    latestKnownEpochMs_ = currentEpochMs;
  }

  // Deduplicate replayed commands across RAM + NVS
  if (isCommandAlreadyProcessed(cmd.commandId)) {
    return;
  }

  if (ownershipState != OwnershipState::OWNED) {
    Serial.printf("[IRRIG] REJECTED cmd=%s: Device not claimed (state=%d)\n",
                  cmd.commandId, static_cast<int>(ownershipState));
    queueCommandReport(cmd.commandId, "FAILED", "Device is not claimed by an active owner");
    return;
  }

  // HIGHEST PRIORITY: STOP_WATERING is ALWAYS executed immediately without delay or clock gates!
  if (cmd.type == CommandType::STOP_WATERING) {
    Serial.printf("[IRRIG] STOP_WATERING received (cmd=%s, state=%s, zone=%s)\n",
                  cmd.commandId,
                  irrigationStateString(state_),
                  cropZoneDisplayName(activeZone_));
    if (state_ == IrrigationState::PUMP_WATERING) {
      // Safe immediate pump cutoff -> 250ms pressure relief -> valve close
      beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", "Stopped by user command");
      if (buzzer_) {
        buzzer_->clearEventLatch(BuzzerEventId::IRRIGATION_DONE);
        buzzer_->triggerEventTransition(BuzzerEventId::IRRIGATION_DONE);
      }
    } else if (state_ == IrrigationState::PUMP_STOPPING ||
               state_ == IrrigationState::CLOSING_VALVE) {
      // Pump is already OFF; preserve the 250ms pressure-relief window instead of slamming valve shut!
      stoppingDueToAbort_ = true;
      snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s", "Stopped by user command");
    } else if (state_ == IrrigationState::OPENING_SELECTED_VALVE ||
               state_ == IrrigationState::QUEUED) {
      beginSafeAbortStopSequence(nowMs, "IRRIGATION_ABORTED", "Stopped by user command");
    } else if (relays_) {
      relays_->emergencyAllOff();
    }
    // A user stop must remain stopped, including when Auto is enabled or the
    // board reboots. CLEAR_EMERGENCY is the explicit release action.
    emergencyStopLatched_ = true;
    const bool saved = persistStopLatch(true);
    snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s", "Stopped by user command");
    queueCommandReport(cmd.commandId, saved ? "COMPLETED" : "FAILED",
                       saved ? "Watering stopped; clear lock to resume" : "Watering stopped, but stop lock could not be saved");
    return;
  }

  // Enforce ownershipEpoch match for all non-stop commands so stale-owner commands cannot execute
  if (currentOwnershipEpoch > 0 && cmd.ownershipEpoch != currentOwnershipEpoch) {
    Serial.printf("[IRRIG] REJECTED cmd=%s: Ownership epoch mismatch (cmd=%lu != device=%lu)\n",
                  cmd.commandId,
                  static_cast<unsigned long>(cmd.ownershipEpoch),
                  static_cast<unsigned long>(currentOwnershipEpoch));
    queueCommandReport(cmd.commandId, "FAILED", "Ownership epoch mismatch");
    return;
  }

  if (cmd.protocolVersion != CommandProtocol::VERSION ||
      bootId_[0] == '\0' || strcmp(cmd.expectedBootId, bootId_) != 0) {
    recordCommandProcessed(cmd.commandId);
    queueCommandReport(cmd.commandId, "FAILED", "Incompatible or interrupted device boot session");
    return;
  }
  const uint64_t effectiveEpochMs = currentWallClockEpochMs(nowMs, currentEpochMs);
  if (!CommandProtocol::isFresh(cmd.createdAtMs, cmd.expiresAtMs, effectiveEpochMs)) {
    recordCommandProcessed(cmd.commandId);
    queueCommandReport(cmd.commandId, "EXPIRED", "Command expired or timestamp invalid");
    return;
  }

  if (cmd.type == CommandType::CLEAR_EMERGENCY) {
    if (clearEmergencyStop()) {
      state_            = determineIdleOrRestrictedState(nowMs, cfg, ownershipState);
      stateEnteredAtMs_ = nowMs;
      Serial.printf("[IRRIG] CLEAR_EMERGENCY succeeded (cmd=%s -> state=%s)\n",
                    cmd.commandId, irrigationStateString(state_));
      queueCommandReport(cmd.commandId, "COMPLETED", "Emergency lockout cleared");
    } else {
      Serial.printf("[IRRIG] CLEAR_EMERGENCY rejected (cmd=%s): hardware fault still active\n",
                    cmd.commandId);
      queueCommandReport(cmd.commandId, "FAILED", "Hardware relay consistency fault still active");
    }
    return;
  }

  if (cmd.type == CommandType::MUTE_BUZZER) {
    if (buzzer_) buzzer_->setMuted(true);
    muteBuzzerRequested_ = true;
    queueCommandReport(cmd.commandId, "COMPLETED", "Buzzer muted");
    return;
  }

  if (!networkOnline_ || state_ == IrrigationState::SELF_TEST || state_ == IrrigationState::BOOT_SAFE) {
    queueCommandReport(cmd.commandId, "FAILED", "Device is not ready for manual watering");
    return;
  }

  if (cmd.type == CommandType::WATER_CROP && cmd.createdAtMs < networkReadySinceEpochMs_) {
    queueCommandReport(cmd.commandId, "EXPIRED", "Connection session changed; send a fresh watering request");
    return;
  }

  if (cmd.type != CommandType::WATER_CROP ||
      (cmd.crop != CropZoneId::TOMATO &&
       cmd.crop != CropZoneId::CHILI &&
       cmd.crop != CropZoneId::EGGPLANT)) {
    queueCommandReport(cmd.commandId, "FAILED", "Invalid command type or crop zone");
    return;
  }

  // Validate millisecond duration strictly against hard safety limits (1,000..15,000 ms).
  // Never let a stale/smaller /config maxRuntimeMs reject valid 4s/8s/12s manual durations!
  const uint32_t maxAllowedMs = Config::DEFAULT_MAX_ZONE_PUMP_ON_MS;
  if (cmd.durationMs < Config::MIN_VALID_PULSE_MS || cmd.durationMs > maxAllowedMs) {
    char msg[80];
    snprintf(msg, sizeof(msg), "Invalid duration %lu ms (expected %lu..%lu ms)",
             static_cast<unsigned long>(cmd.durationMs),
             static_cast<unsigned long>(Config::MIN_VALID_PULSE_MS),
             static_cast<unsigned long>(maxAllowedMs));
    Serial.printf("[IRRIG-DIAG] REJECTED cmd=%s: %s\n", cmd.commandId, msg);
    queueCommandReport(cmd.commandId, "FAILED", msg);
    return;
  }

  // Enforce all legitimate safety conditions (Reservoir Empty/Sensor Fault, Rain Suspension, E-Stop, Loads)
  char rejectReason[80] = {0};
  if (!isGlobalSafetyOk(nowMs, cfg, ownershipState, true, rejectReason, sizeof(rejectReason))) {
    Serial.printf("[IRRIG] REJECTED manual %s (cmd=%s): %s\n",
                  cropZoneDisplayName(cmd.crop), cmd.commandId, rejectReason);
    queueCommandReport(cmd.commandId, "FAILED", rejectReason);
    return;
  }

  // Reject if another irrigation cycle or shutdown transition is currently active
  if (state_ == IrrigationState::QUEUED ||
      state_ == IrrigationState::OPENING_SELECTED_VALVE ||
      state_ == IrrigationState::PUMP_WATERING ||
      state_ == IrrigationState::PUMP_STOPPING ||
      state_ == IrrigationState::CLOSING_VALVE) {
    Serial.printf("[IRRIG] REJECTED cmd=%s: Busy (%s on %s)\n",
                  cmd.commandId,
                  irrigationStateString(state_),
                  cropZoneDisplayName(activeZone_));
    queueCommandReport(cmd.commandId, "FAILED", "Another irrigation cycle is currently active");
    return;
  }

  if (zoneSoakRemainingMs(cmd.crop, nowMs) > 0) {
    Serial.printf("[IRRIG] REJECTED cmd=%s: %s soil is soaking\n",
                  cmd.commandId, cropZoneDisplayName(cmd.crop));
    queueCommandReport(cmd.commandId, "FAILED", "Soaking in progress: soil absorbing water");
    return;
  }

  if (uint32_t(nowMs - lastActuatorOffAtMs_) < CommandProtocol::MIN_RELAY_REST_MS ||
      reportCount_ > Config::CMD_REPORT_QUEUE_CAPACITY - 3) {
    queueCommandReport(cmd.commandId, "FAILED", "Device cooling down or result delivery pending");
    return;
  }
  // Persist before any relay activation; failure must leave the actuators OFF.
  const size_t slot = processedCmdHead_ % Config::PROCESSED_CMD_RING_SIZE;
  if (!persistProcessedCommandSlot(slot, cmd.commandId, (slot + 1) % Config::PROCESSED_CMD_RING_SIZE)) {
    queueCommandReport(cmd.commandId, "FAILED", "Cannot persist duplicate execution guard");
    return;
  }
  recordCommandProcessed(cmd.commandId);
  activeCommandExpiresAtMs_ = cmd.expiresAtMs;
  const uint32_t acceptMs      = millis();
  activeZone_                  = cmd.crop;
  activeRunIsManual_           = true;
  stoppingDueToAbort_          = false;
  snprintf(activeCommandId_, sizeof(activeCommandId_), "%s", cmd.commandId);
  currentTargetDurationMs_     = cmd.durationMs;
  state_                       = IrrigationState::QUEUED;
  stateEnteredAtMs_            = acceptMs;

  Serial.printf("[IRRIG-DIAG] CMD_ACCEPTED t=%lu ms cmd=%s src=MANUAL plant=%s target=%lu ms res=%.1f%%(%s) rain=%s\n",
                static_cast<unsigned long>(acceptMs),
                cmd.commandId,
                cropZoneDisplayName(cmd.crop),
                static_cast<unsigned long>(currentTargetDurationMs_),
                reservoir_ ? reservoir_->reading().waterLevelPct : NAN,
                reservoir_ ? reservoirSysStateString(reservoir_->reading().sysState) : "NULL",
                rainWeather_ ? rainIntegrationStateString(rainWeather_->rainStatus().integrationState) : "NULL");
  queueCommandReport(cmd.commandId, "ACKNOWLEDGED", "Queued for valve opening");
}

void IrrigationController::triggerEmergencyStop(const char* reason) {
  if (isIrrigationCycleActive()) abortActiveCycleHard(millis(), "IRRIGATION_ABORTED", reason);
  emergencyStopLatched_ = true;
  if (relays_) {
    relays_->emergencyAllOff();
  }
  updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
  state_ = IrrigationState::FAULT_LOCKOUT;
  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           reason ? reason : "Emergency Stop");
  Serial.printf("[IRRIG] EMERGENCY STOP LATCHED: %s\n", lastAbortReason_);
  if (buzzer_) {
    buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
  }
  if (events_ && (!reason || strcmp(reason, "RESET_PENDING") != 0)) {
    events_->enqueueEvent("EMERGENCY_STOP",
                          EventSeverity::CRITICAL,
                          "Emergency Stop Activated",
                          lastAbortReason_);
  }
}

bool IrrigationController::clearEmergencyStop() {
  // Finish the pressure-relief/close sequence before admitting another run.
  if (isIrrigationCycleActive()) return false;
  if (relays_) {
    relays_->emergencyAllOff();
    if (!relays_->verifyHardwareConsistency()) {
      return false;
    }
  }
  if (!persistStopLatch(false)) return false;
  updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
  gRtcIrrBreadcrumb.consecutiveResetCount = 0;
  emergencyStopLatched_ = false;
  faultLockoutLatched_  = false;
  stoppingDueToAbort_   = false;
  activeZone_           = CropZoneId::NONE;
  activeRunIsManual_    = false;
  activeCommandId_[0]   = '\0';
  state_                = IrrigationState::IDLE_MONITORING;
  stateEnteredAtMs_     = millis();
  if (buzzer_) {
    buzzer_->clearEventLatch(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
  }
  return true;
}

uint32_t IrrigationController::activePumpElapsedSec(uint32_t nowMs) const {
  if (state_ != IrrigationState::PUMP_WATERING) return 0;
  const int32_t diffMs = static_cast<int32_t>(nowMs - pumpStartedAtMs_);
  if (diffMs <= 0) return 0;
  return static_cast<uint32_t>(diffMs) / 1000UL;
}

uint32_t IrrigationController::activePumpRemainingSec(uint32_t nowMs) const {
  if (state_ == IrrigationState::QUEUED || state_ == IrrigationState::OPENING_SELECTED_VALVE) {
    return (currentTargetDurationMs_ + 999UL) / 1000UL;
  }
  if (state_ != IrrigationState::PUMP_WATERING) return 0;
  const int32_t diffMs = static_cast<int32_t>(nowMs - pumpStartedAtMs_);
  const uint32_t elapsedMs = (diffMs > 0) ? static_cast<uint32_t>(diffMs) : 0UL;
  if (elapsedMs >= currentTargetDurationMs_) return 0;
  return (currentTargetDurationMs_ - elapsedMs + 999UL) / 1000UL;
}

void IrrigationController::startZoneSoak(CropZoneId zone, uint32_t nowMs) {
  const uint8_t idx = static_cast<uint8_t>(zone);
  if (idx >= 3) return;
  zoneSoakStartMs_[idx] = nowMs;
  zoneSoakDurationMs_[idx] = Config::ZONE_SOAK_MS;
  const uint64_t epochNow = currentWallClockEpochMs(nowMs, 0);
  gRtcIrrBreadcrumb.soakUntilEpochMs[idx] = epochNow ? epochNow + Config::ZONE_SOAK_MS : 1;
}

uint32_t IrrigationController::zoneSoakRemainingMs(CropZoneId zone, uint32_t nowMs) const {
  const uint8_t idx = static_cast<uint8_t>(zone);
  if (idx >= 3 || zoneSoakDurationMs_[idx] == 0) return 0;
  const int32_t elapsed = static_cast<int32_t>(nowMs - zoneSoakStartMs_[idx]);
  if (elapsed <= 0) return zoneSoakDurationMs_[idx];
  return static_cast<uint32_t>(elapsed) < zoneSoakDurationMs_[idx]
      ? zoneSoakDurationMs_[idx] - static_cast<uint32_t>(elapsed) : 0;
}

bool IrrigationController::peekPendingCommandReport(CommandExecutionReport& outReport) const {
  if (reportCount_ == 0) return false;
  outReport = reportQueue_[reportHead_];
  return outReport.hasReport;
}

void IrrigationController::popOldestCommandReport() {
  if (reportCount_ == 0) return;
  reportQueue_[reportHead_].hasReport = false;
  reportHead_ = (reportHead_ + 1) % Config::CMD_REPORT_QUEUE_CAPACITY;
  --reportCount_;
}

bool IrrigationController::popPendingCommandReport(CommandExecutionReport& outReport) {
  if (!peekPendingCommandReport(outReport)) return false;
  popOldestCommandReport();
  return true;
}

void IrrigationController::loadProcessedCommandsFromNvs() {
  Preferences prefs;
  if (!prefs.begin(CMD_DEDUPE_NVS_NS, true)) {
    return;
  }
  emergencyStopLatched_ = prefs.getBool("userStop", false);
  if (emergencyStopLatched_) {
    snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s", "Stopped by user command");
  }
  processedCmdHead_ = prefs.getUChar("head", 0) % Config::PROCESSED_CMD_RING_SIZE;
  char key[8];
  for (size_t i = 0; i < Config::PROCESSED_CMD_RING_SIZE; ++i) {
    snprintf(key, sizeof(key), "c%u", static_cast<unsigned int>(i));
    String saved = prefs.getString(key, "");
    if (saved.length() > 0 && saved.length() < sizeof(processedCmdIds_[0])) {
      snprintf(processedCmdIds_[i], sizeof(processedCmdIds_[0]), "%s", saved.c_str());
    } else {
      processedCmdIds_[i][0] = '\0';
    }
  }
  prefs.end();
}

bool IrrigationController::persistStopLatch(bool stopped) {
  Preferences prefs;
  if (!prefs.begin(CMD_DEDUPE_NVS_NS, false)) return false;
  const bool saved = prefs.getBool("userStop", !stopped) == stopped ||
                     prefs.putBool("userStop", stopped) == 1;
  prefs.end();
  return saved;
}

bool IrrigationController::persistProcessedCommandSlot(size_t slotIdx,
                                                       const char* commandId,
                                                       size_t nextHead) {
  Preferences prefs;
  if (!prefs.begin(CMD_DEDUPE_NVS_NS, false)) return false;
  char key[8];
  snprintf(key, sizeof(key), "c%u", static_cast<unsigned int>(slotIdx));
  const bool saved = prefs.putString(key, commandId) == strlen(commandId);
  const bool headSaved = prefs.putUChar("head", static_cast<uint8_t>(nextHead)) == 1;
  prefs.end();
  return saved && headSaved;
}

void IrrigationController::clearProcessedCommandsForReset() {
  memset(zoneSoakDurationMs_, 0, sizeof(zoneSoakDurationMs_));
  memset(gRtcIrrBreadcrumb.soakUntilEpochMs, 0, sizeof(gRtcIrrBreadcrumb.soakUntilEpochMs));
  unknownSoaksAtBoot_ = false;
  gRtcIrrBreadcrumb.unknownSoaksAtBoot = false;
  for (size_t i = 0; i < Config::PROCESSED_CMD_RING_SIZE; ++i) {
    processedCmdIds_[i][0] = '\0';
  }
  processedCmdHead_ = 0;
  for (size_t i = 0; i < Config::CMD_REPORT_QUEUE_CAPACITY; ++i) {
    reportQueue_[i].hasReport = false;
  }
  reportHead_  = 0;
  reportTail_  = 0;
  reportCount_ = 0;

  Preferences prefs;
  if (prefs.begin(CMD_DEDUPE_NVS_NS, false)) {
    prefs.clear();
    prefs.end();
  }
}

bool IrrigationController::peekPendingIrrigationHistory(IrrigationHistoryRecord& outRecord) const {
  if (irrHistoryCount_ == 0) return false;
  outRecord = irrHistoryQueue_[irrHistoryHead_];
  return outRecord.occupied;
}

void IrrigationController::popOldestIrrigationHistory() {
  if (irrHistoryCount_ == 0) return;
  irrHistoryQueue_[irrHistoryHead_].occupied = false;
  irrHistoryHead_ = (irrHistoryHead_ + 1) % Config::IRRIGATION_HISTORY_QUEUE_CAPACITY;
  --irrHistoryCount_;
}

void IrrigationController::clearIrrigationHistoryQueue() {
  for (size_t i = 0; i < Config::IRRIGATION_HISTORY_QUEUE_CAPACITY; ++i) {
    irrHistoryQueue_[i].occupied = false;
  }
  irrHistoryHead_  = 0;
  irrHistoryTail_  = 0;
  irrHistoryCount_ = 0;
}

void IrrigationController::enqueueIrrigationHistory(uint32_t nowMs,
                                                    CropZoneId zone,
                                                    bool isManual,
                                                    bool completed,
                                                    const char* reason,
                                                    uint32_t durationMs) {
  if (zone == CropZoneId::NONE) return;
  if (irrHistoryCount_ >= Config::IRRIGATION_HISTORY_QUEUE_CAPACITY) {
    popOldestIrrigationHistory();
  }

  ++irrHistorySeq_;
  IrrigationHistoryRecord& rec = irrHistoryQueue_[irrHistoryTail_];
  rec.occupied          = true;
  rec.isManual          = isManual;
  rec.completed         = completed;
  rec.startedAtUptimeMs = pumpStartedAtMs_;
  rec.endedAtUptimeMs   = nowMs;
  rec.durationMs        = durationMs;
  rec.endedAtEpochMs    = currentWallClockEpochMs(nowMs, latestKnownEpochMs_);
  if (pumpStartedEpochMs_ > 1700000000000ULL) {
    rec.startedAtEpochMs = pumpStartedEpochMs_;
  } else if (rec.endedAtEpochMs > 1700000000000ULL && rec.endedAtEpochMs >= durationMs) {
    rec.startedAtEpochMs = rec.endedAtEpochMs - durationMs;
  } else {
    rec.startedAtEpochMs = 0ULL;
  }
  rec.minuteOfDay      = computePhMinuteOfDay(rec.startedAtEpochMs);
  rec.startMoisturePct = pumpStartMoisturePct_;
  if (soil_) {
    const SoilZoneStatus& endZs = soil_->zoneStatus(zone);
    rec.endMoisturePct = (endZs.valid && isfinite(endZs.moisturePct)) ? endZs.moisturePct : NAN;
  } else {
    rec.endMoisturePct = NAN;
  }
  rec.recordedOffline = !networkOnline_;
  rec.ownershipEpoch  = ownershipEpoch_;

  snprintf(rec.crop, sizeof(rec.crop), "%s", cropZoneSlug(zone));
  snprintf(rec.reason, sizeof(rec.reason), "%s",
           (reason && reason[0] != '\0') ? reason : (completed ? "Completed" : "Aborted"));
  snprintf(rec.irrigationId, sizeof(rec.irrigationId), "irr_%lu_%s_%lu",
           static_cast<unsigned long>(nowMs),
           cropZoneSlug(zone),
           static_cast<unsigned long>(irrHistorySeq_));

  irrHistoryTail_ = (irrHistoryTail_ + 1) % Config::IRRIGATION_HISTORY_QUEUE_CAPACITY;
  ++irrHistoryCount_;
}

void IrrigationController::abortActiveCycleHard(uint32_t nowMs,
                                                const char* eventType,
                                                const char* reason) {
  if (relays_) {
    relays_->emergencyAllOff("abortActiveCycleHard");
  }
  if (pumpRanThisCycle_) startZoneSoak(activeZone_, nowMs);
  updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
  lastActuatorOffAtMs_ = nowMs;

  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           reason ? reason : "Safety abort");

  Serial.printf("[IRRIG] HARD ABORT: mode=%s plant=%s cmdId=%s reason='%s'\n",
                activeRunIsManual_ ? "MANUAL" : "AUTO",
                cropZoneDisplayName(activeZone_),
                activeRunIsManual_ ? activeCommandId_ : "AUTO",
                lastAbortReason_);

  if (pumpRanThisCycle_ && activeZone_ != CropZoneId::NONE) {
    const int32_t diffMs = static_cast<int32_t>(millis() - pumpStartedAtMs_);
    const uint32_t actualDurationMs = (diffMs > 0) ? static_cast<uint32_t>(diffMs) : 0UL;
    enqueueIrrigationHistory(nowMs,
                             activeZone_,
                             activeRunIsManual_,
                             false,
                             lastAbortReason_,
                             actualDurationMs);
    pumpRanThisCycle_ = false;
  }

  if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
    queueCommandReport(activeCommandId_, "FAILED", lastAbortReason_);
  }

  if (events_ && activeZone_ != CropZoneId::NONE) {
    char msg[144];
    snprintf(msg, sizeof(msg), "Aborted %s irrigation: %s",
             cropZoneTitleName(activeZone_), lastAbortReason_);
    events_->enqueueEvent(eventType ? eventType : "IRRIGATION_ABORTED",
                          EventSeverity::CRITICAL,
                          "Irrigation Aborted",
                          msg,
                          cropZoneSlug(activeZone_));
  }

  stoppingDueToAbort_       = false;
  pendingAbortEventType_[0] = '\0';
  activeZone_               = CropZoneId::NONE;
  activeRunIsManual_        = false;
  activeCommandId_[0]       = '\0';
  state_                    = (emergencyStopLatched_ || faultLockoutLatched_)
                                  ? IrrigationState::FAULT_LOCKOUT
                                  : IrrigationState::IDLE_MONITORING;
  stateEnteredAtMs_         = nowMs;
}

void IrrigationController::beginSafeAbortStopSequence(uint32_t nowMs,
                                                      const char* eventType,
                                                      const char* reason) {
  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           reason ? reason : "Safety restriction");
  snprintf(pendingAbortEventType_, sizeof(pendingAbortEventType_), "%s",
           eventType ? eventType : "IRRIGATION_ABORTED");

  // If pump hasn't energized yet, close valve immediately without needing pressure rundown
  if (!relays_ || !relays_->isPumpOn()) {
    if (relays_) relays_->closeAllValves("beginSafeAbortStopSequence:prePump");
    if (!pumpRanThisCycle_) updateRtcActiveBreadcrumb(false, CropZoneId::NONE, false);
    lastActuatorOffAtMs_ = nowMs;
    stoppingDueToAbort_ = true;
    state_              = IrrigationState::CLOSING_VALVE;
    stateEnteredAtMs_   = nowMs;
    return;
  }

  // Pump is running: turn PUMP OFF first, hold valve open 250ms for pressure relief, then close valve
  relays_->setPump(false, "beginSafeAbortStopSequence");
  pumpStoppedAtMs_    = nowMs;
  pumpStopRecorded_   = true;
  stoppingDueToAbort_ = true;
  state_              = IrrigationState::PUMP_STOPPING;
  stateEnteredAtMs_   = nowMs;

  Serial.printf("[IRRIG-DIAG] SAFE_STOP_START t=%lu ms mode=%s plant=%s cmdId=%s ran=%lu/%lu ms reason='%s'\n",
                static_cast<unsigned long>(nowMs),
                activeRunIsManual_ ? "MANUAL" : "AUTO",
                cropZoneDisplayName(activeZone_),
                activeRunIsManual_ ? activeCommandId_ : "AUTO",
                static_cast<unsigned long>(pumpRanThisCycle_ ? uint32_t(nowMs - pumpStartedAtMs_) : 0UL),
                static_cast<unsigned long>(currentTargetDurationMs_),
                lastAbortReason_);
}

void IrrigationController::beginNormalStopSequence(uint32_t nowMs,
                                                   const char* completionReason) {
  if (relays_) {
    relays_->setPump(false, "beginNormalStopSequence");
  }
  pumpStoppedAtMs_    = nowMs;
  pumpStopRecorded_   = true;
  stoppingDueToAbort_ = false;
  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           completionReason ? completionReason : "Completed");
  state_            = IrrigationState::PUMP_STOPPING;
  stateEnteredAtMs_ = nowMs;
  Serial.printf("[IRRIG-DIAG] NORMAL_STOP_START t=%lu ms mode=%s plant=%s cmdId=%s ran=%lu/%lu ms reason='%s'\n",
                static_cast<unsigned long>(nowMs),
                activeRunIsManual_ ? "MANUAL" : "AUTO",
                cropZoneDisplayName(activeZone_),
                activeRunIsManual_ ? activeCommandId_ : "AUTO",
                static_cast<unsigned long>(pumpRanThisCycle_ ? uint32_t(nowMs - pumpStartedAtMs_) : 0UL),
                static_cast<unsigned long>(currentTargetDurationMs_),
                lastAbortReason_);
}

bool IrrigationController::isGlobalSafetyOk(uint32_t nowMs,
                                            const RuntimeConfig& cfg,
                                            OwnershipState ownershipState,
                                            bool isManualRequest,
                                            char* outRejectReason,
                                            size_t reasonLen) const {
  (void)isManualRequest;
  if (ownershipState != OwnershipState::OWNED) {
    snprintf(outRejectReason, reasonLen, "Device not claimed by an active owner");
    return false;
  }
  if (emergencyStopLatched_ || faultLockoutLatched_) {
    snprintf(outRejectReason, reasonLen, "Emergency stop or fault lockout is active");
    return false;
  }
  if (!cfg.physicalLoadsEnabled) {
    snprintf(outRejectReason, reasonLen, "Watering output is paused in Device Settings");
    return false;
  }
  // Reservoir validation & empty protection enforced for BOTH Manual and Automatic irrigation!
  if (!reservoir_ || !reservoir_->isPumpAllowed(nowMs)) {
    snprintf(outRejectReason, reasonLen, "%s",
             reservoir_ ? reservoir_->blockReason(nowMs) : "Reservoir sensor unavailable");
    return false;
  }
  // Confirmed rain suspension enforced for BOTH Manual and Automatic irrigation!
  if (rainWeather_ && rainWeather_->isIrrigationSuspendedByRain(cfg)) {
    snprintf(outRejectReason, reasonLen,
             "Rain confirmed. Irrigation is temporarily suspended.");
    return false;
  }
  if (!isManualRequest && cfg.mode == DeviceMode::OUTDOOR && rainWeather_) {
    if (!rainWeather_->isAutoWateringAllowedByWeather(cfg)) {
      snprintf(outRejectReason, reasonLen, "Outdoor rain sensor check blocked auto-watering");
      return false;
    }
  }
  return true;
}

bool IrrigationController::isZoneEligibleForAuto(CropZoneId zone,
                                                 uint32_t nowMs,
                                                 const RuntimeConfig& cfg) const {
  const uint8_t idx = static_cast<uint8_t>(zone);
  if (idx >= 3 || !soil_) return false;

  const SoilZoneConfig& zcfg = cfg.zones[idx];
  const SoilZoneStatus& zst  = soil_->zoneStatus(zone);

  if (!zcfg.enabled) return false;
  if (!zst.valid || !isfinite(zst.moisturePct)) return false;
  if (!zst.needsWater || zst.moisturePct >= zcfg.stopThresholdPct) return false;
  return zoneSoakRemainingMs(zone, nowMs) == 0;
}

CropZoneId IrrigationController::selectNextEligibleZoneRoundRobin(
    uint32_t nowMs,
    const RuntimeConfig& cfg) {
  for (uint8_t offset = 0; offset < 3; ++offset) {
    const uint8_t idx = (roundRobinCursor_ + offset) % 3;
    const CropZoneId candidate = static_cast<CropZoneId>(idx);
    if (isZoneEligibleForAuto(candidate, nowMs, cfg)) {
      roundRobinCursor_ = (idx + 1) % 3;
      return candidate;
    }
  }
  return CropZoneId::NONE;
}

bool IrrigationController::isCommandAlreadyProcessed(const char* commandId) const {
  for (size_t i = 0; i < Config::PROCESSED_CMD_RING_SIZE; ++i) {
    if (processedCmdIds_[i][0] != '\0' &&
        strcmp(processedCmdIds_[i], commandId) == 0) {
      return true;
    }
  }
  return false;
}

void IrrigationController::recordCommandProcessed(const char* commandId) {
  const size_t slot = processedCmdHead_ % Config::PROCESSED_CMD_RING_SIZE;
  snprintf(processedCmdIds_[slot],
           sizeof(processedCmdIds_[0]),
           "%s",
           commandId);
  processedCmdHead_ = (slot + 1) % Config::PROCESSED_CMD_RING_SIZE;
}

void IrrigationController::queueCommandReport(const char* commandId,
                                              const char* state,
                                              const char* reason) {
  if (!commandId || commandId[0] == '\0' || !state) return;
  // Reserve the remaining execution transitions even under a flood of rejected requests.
  if (isIrrigationCycleActive() && strcmp(commandId, activeCommandId_) != 0 &&
      reportCount_ >= Config::CMD_REPORT_QUEUE_CAPACITY - 2) return;

  if (reportCount_ >= Config::CMD_REPORT_QUEUE_CAPACITY) {
    // Retain existing delivery evidence and stop accepting further watering.
    faultLockoutLatched_ = true;
    if (relays_) relays_->emergencyAllOff("commandReportOverflow");
    Serial.printf("[CMD-DIAG] REPORT_QUEUE_FULL cmd=%s state=%s\n", commandId, state);
    return;
  }
  if (CommandProtocol::isTerminal(state) && !isCommandAlreadyProcessed(commandId)) recordCommandProcessed(commandId);

  CommandExecutionReport& rep = reportQueue_[reportTail_];
  rep.hasReport   = true;
  rep.updatedAtMs = millis();
  rep.ownershipEpoch = ownershipEpoch_;
  rep.executionDurationMs = strcmp(state, "ACKNOWLEDGED") != 0 &&
      strcmp(commandId, activeCommandId_) == 0 && pumpStartedAtMs_ != 0
      ? uint32_t((pumpStoppedAtMs_ != 0 ? pumpStoppedAtMs_ : millis()) - pumpStartedAtMs_) : 0;
  Serial.printf("[CMD-DIAG] TRANSITION cmd=%s state=%s t=%lu duration=%lu ms\n",
                commandId, state, static_cast<unsigned long>(rep.updatedAtMs),
                static_cast<unsigned long>(rep.executionDurationMs));
  snprintf(rep.commandId, sizeof(rep.commandId), "%s", commandId);
  snprintf(rep.state, sizeof(rep.state), "%s", state);
  snprintf(rep.reason, sizeof(rep.reason), "%s", reason ? reason : "");

  reportTail_ = (reportTail_ + 1) % Config::CMD_REPORT_QUEUE_CAPACITY;
  ++reportCount_;
}
