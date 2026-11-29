#include "IrrigationController.h"
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

namespace {
constexpr const char* CMD_DEDUPE_NVS_NS = "spc_cmds";

uint64_t currentWallClockEpochMs(uint32_t nowMs) {
  time_t nowSec = time(nullptr);
  if (nowSec > 1700000000L) {
    return static_cast<uint64_t>(nowSec) * 1000ULL + (nowMs % 1000ULL);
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
                                 EventNotificationManager* events) {
  relays_      = relays;
  soil_        = soil;
  reservoir_   = reservoir;
  rainWeather_ = rainWeather;
  buzzer_      = buzzer;
  events_      = events;

  if (relays_) {
    relays_->emergencyAllOff();
  }
  loadProcessedCommandsFromNvs();
  state_            = IrrigationState::SELF_TEST;
  stateEnteredAtMs_ = millis();
}

void IrrigationController::serviceSafetyInterlocks(uint32_t nowMs,
                                                   const RuntimeConfig& cfg,
                                                   OwnershipState ownershipState) {
  if (!relays_) return;

  // 1. Verify relay state invariants on every 25ms safety pass
  if (!relays_->verifyHardwareConsistency()) {
    faultLockoutLatched_ = true;
    abortActiveCycle(nowMs, "POWER_OR_RELAY_FAULT", "Relay state consistency check failed");
    if (buzzer_) buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
    return;
  }

  // 2. If notOwned or resetPending, ensure all outputs are strictly OFF
  if (ownershipState != OwnershipState::OWNED) {
    if (relays_->isPumpOn() || relays_->activeValveZone() != CropZoneId::NONE) {
      abortActiveCycle(nowMs, "IRRIGATION_ABORTED", "Device unclaimed or reset pending");
    }
    return;
  }

  // 3. Emergency stop or fault lockout preempts all states
  if (emergencyStopLatched_ || faultLockoutLatched_) {
    relays_->emergencyAllOff();
    state_ = IrrigationState::FAULT_LOCKOUT;
    return;
  }

  const bool isActivelyWatering =
      (state_ == IrrigationState::OPENING_SELECTED_VALVE ||
       state_ == IrrigationState::PUMP_WATERING ||
       state_ == IrrigationState::PUMP_STOPPING);

  if (!isActivelyWatering) return;

  // 4. Reservoir & Outdoor Rain safety checks apply to AUTOMATIC irrigation.
  // Manual app button runs directly without automatic sensor/weather logic blocks!
  if (!activeRunIsManual_) {
    if (reservoir_ && !reservoir_->isPumpAllowed()) {
      abortActiveCycle(nowMs, "IRRIGATION_ABORTED", "Reservoir critical, empty, or sensor fault");
      return;
    }

    if (cfg.mode == DeviceMode::OUTDOOR && rainWeather_ &&
        rainWeather_->rainStatus().rainSuspensionLatched) {
      abortActiveCycle(nowMs, "IRRIGATION_ABORTED", "Confirmed rain suspension triggered");
      state_ = IrrigationState::SUSPENDED_RAIN;
      return;
    }
  }

  // 6. Hard maximum pump runtime guard
  if (state_ == IrrigationState::PUMP_WATERING) {
    const uint32_t pumpElapsed = uint32_t(nowMs - pumpStartedAtMs_);
    const uint8_t zIdx = static_cast<uint8_t>(activeZone_);
    const uint32_t maxZoneMs = (zIdx < 3) ? cfg.zones[zIdx].maxPumpOnMs
                                          : Config::DEFAULT_MAX_ZONE_PUMP_ON_MS;

    if (pumpElapsed > Config::GLOBAL_HARD_MAX_PUMP_ON_MS ||
        pumpElapsed > maxZoneMs + 2000) {
      faultLockoutLatched_ = true;
      abortActiveCycle(nowMs, "POWER_OR_RELAY_FAULT", "Maximum pump runtime limit exceeded");
      if (buzzer_) buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
      return;
    }
  }
}

void IrrigationController::advanceStateMachine(uint32_t nowMs,
                                               const RuntimeConfig& cfg,
                                               OwnershipState ownershipState) {
  if (!relays_ || !soil_ || !reservoir_ || !rainWeather_) return;

  // Expire completed per-zone soaking timers independently
  for (uint8_t i = 0; i < 3; ++i) {
    if (zoneSoaking_[i] && uint32_t(nowMs - zoneSoakStartMs_[i]) >= cfg.zones[i].soakSettleMs) {
      zoneSoaking_[i] = false;
    }
  }

  if (emergencyStopLatched_ || faultLockoutLatched_) {
    relays_->emergencyAllOff();
    state_ = IrrigationState::FAULT_LOCKOUT;
    return;
  }

  if (ownershipState != OwnershipState::OWNED) {
    relays_->emergencyAllOff();
    state_ = IrrigationState::IDLE_MONITORING;
    return;
  }

  switch (state_) {
    case IrrigationState::BOOT_SAFE:
    case IrrigationState::SELF_TEST: {
      relays_->emergencyAllOff();
      if (uint32_t(nowMs - stateEnteredAtMs_) >= 3500) {
        state_            = IrrigationState::IDLE_MONITORING;
        stateEnteredAtMs_ = nowMs;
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
      if (cfg.mode == DeviceMode::INDOOR ||
          !rainWeather_->rainStatus().rainSuspensionLatched) {
        state_            = IrrigationState::IDLE_MONITORING;
        stateEnteredAtMs_ = nowMs;
      }
      break;
    }

    case IrrigationState::IDLE_MONITORING: {
      if (cfg.mode == DeviceMode::OUTDOOR &&
          rainWeather_->rainStatus().rainSuspensionLatched) {
        state_            = IrrigationState::SUSPENDED_RAIN;
        stateEnteredAtMs_ = nowMs;
        break;
      }

      // If user switched dashboard to Manual Irrigation mode, skip unattended automatic starts
      if (!cfg.autoIrrigationEnabled) {
        break;
      }

      char rejectReason[64] = {0};
      if (!isGlobalSafetyOk(cfg, ownershipState, false, rejectReason, sizeof(rejectReason))) {
        break;
      }

      const CropZoneId nextCrop = selectNextEligibleZoneRoundRobin(nowMs, cfg);
      if (nextCrop != CropZoneId::NONE) {
        activeZone_              = nextCrop;
        activeRunIsManual_       = false;
        activeCommandId_[0]      = '\0';
        const uint8_t zIdx       = static_cast<uint8_t>(nextCrop);
        currentTargetDurationMs_ = constrain(cfg.zones[zIdx].pulseDurationMs,
                                             1000UL,
                                             cfg.zones[zIdx].maxPumpOnMs);
        state_                   = IrrigationState::QUEUED;
        stateEnteredAtMs_        = nowMs;
      }
      break;
    }

    case IrrigationState::QUEUED: {
      char rejectReason[64] = {0};
      if (!isGlobalSafetyOk(cfg, ownershipState, activeRunIsManual_,
                            rejectReason, sizeof(rejectReason))) {
        abortActiveCycle(nowMs, "IRRIGATION_ABORTED", rejectReason);
        break;
      }

      // STEP 1: Confirm all relays OFF, then open ONLY the selected crop solenoid valve
      relays_->emergencyAllOff();
      if (!relays_->openSingleValve(activeZone_)) {
        abortActiveCycle(nowMs, "POWER_OR_RELAY_FAULT", "Failed to open selected crop valve");
        break;
      }
      state_            = IrrigationState::OPENING_SELECTED_VALVE;
      stateEnteredAtMs_ = nowMs;
      break;
    }

    case IrrigationState::OPENING_SELECTED_VALVE: {
      // STEP 2: Wait nonblocking valve-opening settling time (400ms) before starting pump
      if (uint32_t(nowMs - stateEnteredAtMs_) < Config::VALVE_OPEN_SETTLE_MS) {
        break;
      }

      char rejectReason[64] = {0};
      if (!isGlobalSafetyOk(cfg, ownershipState, activeRunIsManual_,
                            rejectReason, sizeof(rejectReason))) {
        abortActiveCycle(nowMs, "IRRIGATION_ABORTED", rejectReason);
        break;
      }

      // STEP 3: Activate shared water pump
      if (!relays_->setPump(true)) {
        abortActiveCycle(nowMs, "POWER_OR_RELAY_FAULT", "Pump refused to start safely");
        break;
      }

      pumpStartedAtMs_      = nowMs;
      pumpStoppedAtMs_      = 0;
      pumpStartedEpochMs_   = currentWallClockEpochMs(nowMs);
      pumpRanThisCycle_     = true;
      {
        const SoilZoneStatus& startZs = soil_->zoneStatus(activeZone_);
        pumpStartMoisturePct_ = (startZs.valid && isfinite(startZs.moisturePct))
                                    ? startZs.moisturePct
                                    : NAN;
      }
      state_                = IrrigationState::PUMP_WATERING;
      stateEnteredAtMs_     = nowMs;

      if (buzzer_) {
        buzzer_->clearEventLatch(BuzzerEventId::IRRIGATION_START);
        buzzer_->triggerEventTransition(BuzzerEventId::IRRIGATION_START);
      }

      if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
        queueCommandReport(activeCommandId_, "RUNNING", "Watering in progress");
      }

      if (events_) {
        char msg[112];
        snprintf(msg, sizeof(msg), "Started %s watering for %s (%lu s pulse).",
                 activeRunIsManual_ ? "manual" : "automatic",
                 cropZoneDisplayName(activeZone_),
                 static_cast<unsigned long>(currentTargetDurationMs_ / 1000));
        events_->enqueueEvent("IRRIGATION_STARTED",
                              EventSeverity::INFO,
                              "Irrigation Started",
                              msg,
                              cropZoneSlug(activeZone_),
                              static_cast<float>(currentTargetDurationMs_ / 1000));
      }
      break;
    }

    case IrrigationState::PUMP_WATERING: {
      const uint32_t elapsedMs = uint32_t(nowMs - pumpStartedAtMs_);
      const uint8_t  zIdx      = static_cast<uint8_t>(activeZone_);

      // Check if soil already reached stop threshold during automatic run
      const SoilZoneStatus& zs = soil_->zoneStatus(activeZone_);
      if (!activeRunIsManual_ && zs.valid &&
          zs.moisturePct >= cfg.zones[zIdx].stopThresholdPct) {
        beginNormalStopSequence(nowMs, "Target soil moisture reached");
        break;
      }

      // Check if pulse duration completed
      if (elapsedMs >= currentTargetDurationMs_) {
        beginNormalStopSequence(nowMs, "Scheduled watering pulse completed");
      }
      break;
    }

    case IrrigationState::PUMP_STOPPING: {
      // STEP 4: Pump is already OFF; wait 250ms pressure run-down before closing valve
      if (uint32_t(nowMs - stateEnteredAtMs_) >= Config::PUMP_STOP_SETTLE_MS) {
        relays_->closeAllValves();
        state_            = IrrigationState::CLOSING_VALVE;
        stateEnteredAtMs_ = nowMs;
      }
      break;
    }

    case IrrigationState::CLOSING_VALVE: {
      // STEP 5: Valve closed -> record completion & enter soak-settle period
      soil_->recordZoneWatered(activeZone_, nowMs);

      if (pumpRanThisCycle_ && activeZone_ != CropZoneId::NONE) {
        const uint32_t stopRefMs = (pumpStoppedAtMs_ >= pumpStartedAtMs_) ? pumpStoppedAtMs_ : nowMs;
        const uint32_t actualDurationMs = uint32_t(stopRefMs - pumpStartedAtMs_);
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
        queueCommandReport(activeCommandId_, "DONE", "Manual watering pulse completed");
      }

      if (events_) {
        char msg[112];
        snprintf(msg, sizeof(msg),
                 "Completed watering pulse for %s. Waiting soak settle before rechecking moisture.",
                 cropZoneDisplayName(activeZone_));
        events_->enqueueEvent("IRRIGATION_COMPLETED",
                              EventSeverity::INFO,
                              "Irrigation Completed",
                              msg,
                              cropZoneSlug(activeZone_));
      }

      const uint8_t zIdx = static_cast<uint8_t>(activeZone_);
      if (zIdx < 3) {
        zoneSoaking_[zIdx]     = true;
        zoneSoakStartMs_[zIdx] = nowMs;
      }

      state_            = IrrigationState::SOAK_SETTLE;
      stateEnteredAtMs_ = nowMs;
      break;
    }

    case IrrigationState::SOAK_SETTLE: {
      const uint8_t  zIdx   = static_cast<uint8_t>(activeZone_);
      const uint32_t soakMs = (zIdx < 3) ? cfg.zones[zIdx].soakSettleMs
                                         : Config::DEFAULT_SOAK_SETTLE_MS;
      if (uint32_t(nowMs - stateEnteredAtMs_) >= soakMs) {
        if (zIdx < 3) {
          zoneSoaking_[zIdx] = false;
        }
        activeZone_         = CropZoneId::NONE;
        activeRunIsManual_  = false;
        activeCommandId_[0] = '\0';
        state_              = IrrigationState::IDLE_MONITORING;
        stateEnteredAtMs_   = nowMs;
      }
      break;
    }

    case IrrigationState::FAULT_LOCKOUT:
    default:
      relays_->emergencyAllOff();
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

  // Deduplicate replayed commands
  if (isCommandAlreadyProcessed(cmd.commandId)) {
    return;
  }
  recordCommandProcessed(cmd.commandId);

  // Verify device is claimed/OWNED (do not reject valid owner/operator commands over NVS vs /meta epoch drift)
  (void)currentOwnershipEpoch;
  if (ownershipState != OwnershipState::OWNED) {
    queueCommandReport(cmd.commandId, "REJECTED", "Device is not claimed by an active owner");
    return;
  }

  // Always allow STOP_WATERING with highest priority regardless of clock sync
  if (cmd.type == CommandType::STOP_WATERING) {
    if (state_ == IrrigationState::OPENING_SELECTED_VALVE ||
        state_ == IrrigationState::PUMP_WATERING ||
        state_ == IrrigationState::QUEUED) {
      abortActiveCycle(nowMs, "IRRIGATION_ABORTED", "Stopped by user command");
      if (buzzer_) {
        buzzer_->clearEventLatch(BuzzerEventId::IRRIGATION_DONE);
        buzzer_->triggerEventTransition(BuzzerEventId::IRRIGATION_DONE);
      }
    } else if (relays_) {
      relays_->emergencyAllOff();
    }
    queueCommandReport(cmd.commandId, "DONE", "Stopped immediately");
    return;
  }

  if (cmd.type == CommandType::CLEAR_EMERGENCY) {
    clearEmergencyStop();
    queueCommandReport(cmd.commandId, "DONE", "Emergency lockout cleared");
    return;
  }

  if (cmd.type == CommandType::MUTE_BUZZER) {
    if (buzzer_) buzzer_->setMuted(true);
    queueCommandReport(cmd.commandId, "DONE", "Buzzer muted");
    return;
  }

  // Validate command expiration so delayed offline commands NEVER start watering on reconnect.
  // Only compare wall-clock (currentEpochMs > cmd.expiresAtMs) after NTP has synced (> 1.7e12 ms).
  const bool ntpSynced = (currentEpochMs > 1700000000000ULL);
  if (cmd.expiresAtMs == 0 ||
      (ntpSynced && currentEpochMs > cmd.expiresAtMs) ||
      (cmd.createdAtMs > 0 && (cmd.expiresAtMs - cmd.createdAtMs) > Config::MANUAL_CMD_MAX_TTL_MS)) {
    queueCommandReport(cmd.commandId, "REJECTED", "Command expired before execution");
    if (events_) {
      events_->enqueueEvent("MANUAL_COMMAND_REJECTED",
                            EventSeverity::WARNING,
                            "Manual Command Expired",
                            "Rejected expired watering request to prevent delayed watering.");
    }
    return;
  }

  if (cmd.type != CommandType::WATER_CROP ||
      (cmd.crop != CropZoneId::TOMATO &&
       cmd.crop != CropZoneId::CHILI &&
       cmd.crop != CropZoneId::EGGPLANT)) {
    queueCommandReport(cmd.commandId, "REJECTED", "Invalid command type or crop zone");
    return;
  }

  // Reject only if another watering cycle is actively running (manual button still works even if auto is in SUSPENDED_RAIN!)
  if (state_ != IrrigationState::IDLE_MONITORING &&
      state_ != IrrigationState::SOAK_SETTLE &&
      state_ != IrrigationState::SUSPENDED_RAIN) {
    queueCommandReport(cmd.commandId, "REJECTED", "BUSY: Another irrigation cycle is active");
    if (events_) {
      events_->enqueueEvent("MANUAL_COMMAND_REJECTED",
                            EventSeverity::INFO,
                            "Manual Watering Busy",
                            "Cannot start manual watering while another zone is active.",
                            cropZoneSlug(cmd.crop));
    }
    return;
  }

  // Plant-specific soaking safety: block manual watering while THIS plant's soil is absorbing water.
  // Other zones remain eligible when pump and valves are idle during SOAK_SETTLE.
  if ((state_ == IrrigationState::SOAK_SETTLE && activeZone_ == cmd.crop) ||
      isZoneSoaking(cmd.crop, nowMs, cfg)) {
    queueCommandReport(cmd.commandId, "REJECTED", "Soaking in progress: soil absorbing water");
    if (events_) {
      events_->enqueueEvent("MANUAL_COMMAND_REJECTED",
                            EventSeverity::INFO,
                            "Soaking in Progress",
                            "Manual watering blocked while soil is absorbing previous watering.",
                            cropZoneSlug(cmd.crop));
    }
    return;
  }

  char rejectReason[64] = {0};
  if (!isGlobalSafetyOk(cfg, ownershipState, true, rejectReason, sizeof(rejectReason))) {
    queueCommandReport(cmd.commandId, "REJECTED", rejectReason);
    if (events_) {
      events_->enqueueEvent("MANUAL_COMMAND_REJECTED",
                            EventSeverity::WARNING,
                            "Manual Watering Blocked",
                            rejectReason,
                            cropZoneSlug(cmd.crop));
    }
    return;
  }

  const uint8_t zIdx = static_cast<uint8_t>(cmd.crop);
  activeZone_        = cmd.crop;
  activeRunIsManual_ = true;
  snprintf(activeCommandId_, sizeof(activeCommandId_), "%s", cmd.commandId);
  currentTargetDurationMs_ = constrain(cmd.durationMs, 1000UL, cfg.zones[zIdx].maxPumpOnMs);
  state_                   = IrrigationState::QUEUED;
  stateEnteredAtMs_        = nowMs;

  queueCommandReport(cmd.commandId, "ACCEPTED", "Queued for valve opening");
}

void IrrigationController::triggerEmergencyStop(const char* reason) {
  emergencyStopLatched_ = true;
  if (relays_) {
    relays_->emergencyAllOff();
  }
  state_ = IrrigationState::FAULT_LOCKOUT;
  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           reason ? reason : "Emergency Stop");
  if (buzzer_) {
    buzzer_->triggerEventTransition(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
  }
  if (events_) {
    events_->enqueueEvent("EMERGENCY_STOP",
                          EventSeverity::CRITICAL,
                          "Emergency Stop Activated",
                          lastAbortReason_);
  }
}

void IrrigationController::clearEmergencyStop() {
  if (relays_) {
    relays_->emergencyAllOff();
  }
  emergencyStopLatched_ = false;
  faultLockoutLatched_  = false;
  activeZone_           = CropZoneId::NONE;
  state_                = IrrigationState::IDLE_MONITORING;
  stateEnteredAtMs_     = millis();
  if (buzzer_) {
    buzzer_->clearEventLatch(BuzzerEventId::CRITICAL_SYSTEM_FAULT);
  }
}

uint32_t IrrigationController::activePumpElapsedSec(uint32_t nowMs) const {
  if (state_ != IrrigationState::PUMP_WATERING) return 0;
  return uint32_t(nowMs - pumpStartedAtMs_) / 1000;
}

bool IrrigationController::isZoneSoaking(CropZoneId zone,
                                         uint32_t nowMs,
                                         const RuntimeConfig& cfg) const {
  const uint8_t zIdx = static_cast<uint8_t>(zone);
  if (zIdx >= 3) return false;
  if (!zoneSoaking_[zIdx]) return false;
  return uint32_t(nowMs - zoneSoakStartMs_[zIdx]) < cfg.zones[zIdx].soakSettleMs;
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

void IrrigationController::persistProcessedCommandSlot(size_t slotIdx,
                                                       const char* commandId,
                                                       size_t nextHead) {
  Preferences prefs;
  if (!prefs.begin(CMD_DEDUPE_NVS_NS, false)) {
    return;
  }
  char key[8];
  snprintf(key, sizeof(key), "c%u", static_cast<unsigned int>(slotIdx));
  prefs.putString(key, commandId ? commandId : "");
  prefs.putUChar("head", static_cast<uint8_t>(nextHead % Config::PROCESSED_CMD_RING_SIZE));
  prefs.end();
}

void IrrigationController::clearProcessedCommandsForReset() {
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
  rec.endedAtEpochMs    = currentWallClockEpochMs(nowMs);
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
           rec.crop,
           static_cast<unsigned long>(irrHistorySeq_));

  irrHistoryTail_ = (irrHistoryTail_ + 1) % Config::IRRIGATION_HISTORY_QUEUE_CAPACITY;
  ++irrHistoryCount_;
}

void IrrigationController::abortActiveCycle(uint32_t nowMs,
                                            const char* eventType,
                                            const char* reason) {
  // Always stop pump first, then close valves immediately on safety abort
  if (relays_) {
    relays_->emergencyAllOff();
  }

  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           reason ? reason : "Safety abort");

  if (pumpRanThisCycle_ && activeZone_ != CropZoneId::NONE) {
    const uint32_t actualDurationMs = uint32_t(nowMs - pumpStartedAtMs_);
    enqueueIrrigationHistory(nowMs,
                             activeZone_,
                             activeRunIsManual_,
                             false,
                             lastAbortReason_,
                             actualDurationMs);
    pumpRanThisCycle_ = false;
  }

  if (activeRunIsManual_ && activeCommandId_[0] != '\0') {
    queueCommandReport(activeCommandId_, "ABORTED", lastAbortReason_);
  }

  if (events_ && activeZone_ != CropZoneId::NONE) {
    char msg[112];
    snprintf(msg, sizeof(msg), "Aborted %s irrigation: %s.",
             cropZoneDisplayName(activeZone_), lastAbortReason_);
    events_->enqueueEvent(eventType ? eventType : "IRRIGATION_ABORTED",
                          EventSeverity::CRITICAL,
                          "Irrigation Aborted",
                          msg,
                          cropZoneSlug(activeZone_));
  }

  activeZone_         = CropZoneId::NONE;
  activeRunIsManual_  = false;
  activeCommandId_[0] = '\0';
  state_              = (emergencyStopLatched_ || faultLockoutLatched_)
                            ? IrrigationState::FAULT_LOCKOUT
                            : IrrigationState::IDLE_MONITORING;
  stateEnteredAtMs_   = nowMs;
}

void IrrigationController::beginNormalStopSequence(uint32_t nowMs,
                                                   const char* completionReason) {
  // Normal shutdown: turn PUMP OFF first, keep valve open briefly for pressure relief
  if (relays_) {
    relays_->setPump(false);
  }
  pumpStoppedAtMs_ = nowMs;
  snprintf(lastAbortReason_, sizeof(lastAbortReason_), "%s",
           completionReason ? completionReason : "Completed");
  state_            = IrrigationState::PUMP_STOPPING;
  stateEnteredAtMs_ = nowMs;
}

bool IrrigationController::isGlobalSafetyOk(const RuntimeConfig& cfg,
                                            OwnershipState ownershipState,
                                            bool isManualRequest,
                                            char* outRejectReason,
                                            size_t reasonLen) const {
  if (ownershipState != OwnershipState::OWNED) {
    snprintf(outRejectReason, reasonLen, "Device not claimed by an active owner");
    return false;
  }
  if (emergencyStopLatched_ || faultLockoutLatched_) {
    snprintf(outRejectReason, reasonLen, "Emergency stop or fault lockout is active");
    return false;
  }
  // Manual button commands from the app bypass automatic reservoir, rain, and weather gates!
  if (isManualRequest) {
    return true;
  }
  if (!reservoir_ || !reservoir_->isPumpAllowed()) {
    snprintf(outRejectReason, reasonLen, "Reservoir level critical, empty, or sensor invalid");
    return false;
  }
  if (cfg.mode == DeviceMode::OUTDOOR && rainWeather_) {
    if (rainWeather_->rainStatus().rainSuspensionLatched) {
      snprintf(outRejectReason, reasonLen, "Rain suspension latch is active");
      return false;
    }
    if (!rainWeather_->isAutoWateringAllowedByWeather(cfg)) {
      snprintf(outRejectReason, reasonLen, "Outdoor weather forecast unavailable or stale");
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
  // Hysteresis rule:
  // - SoilMoistureManager latches needsWater=true when moisturePct <= startThresholdPct
  // - SoilMoistureManager clears needsWater=false when moisturePct >= stopThresholdPct
  // Keep pulsing across soak/cooldown cycles until moisture reaches stopThresholdPct!
  if (!zst.needsWater || zst.moisturePct >= zcfg.stopThresholdPct) return false;

  // Enforce per-zone cooldown between watering pulses
  if (zst.lastWateredAtMs != 0 &&
      uint32_t(nowMs - zst.lastWateredAtMs) < zcfg.cooldownMs) {
    return false;
  }
  return true;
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
  persistProcessedCommandSlot(slot, processedCmdIds_[slot], processedCmdHead_);
}

void IrrigationController::queueCommandReport(const char* commandId,
                                              const char* state,
                                              const char* reason) {
  if (!commandId || commandId[0] == '\0' || !state) return;

  // Coalesce non-terminal update in-place if the tail is already for the same commandId
  if (reportCount_ > 0) {
    const size_t lastIdx =
        (reportTail_ + Config::CMD_REPORT_QUEUE_CAPACITY - 1) % Config::CMD_REPORT_QUEUE_CAPACITY;
    CommandExecutionReport& tailRep = reportQueue_[lastIdx];
    if (tailRep.hasReport && strcmp(tailRep.commandId, commandId) == 0 && !tailRep.isTerminal()) {
      tailRep.updatedAtMs = millis();
      snprintf(tailRep.state, sizeof(tailRep.state), "%s", state);
      snprintf(tailRep.reason, sizeof(tailRep.reason), "%s", reason ? reason : "");
      return;
    }
  }

  if (reportCount_ >= Config::CMD_REPORT_QUEUE_CAPACITY) {
    // Evict oldest non-terminal report first; otherwise evict oldest
    popOldestCommandReport();
  }

  CommandExecutionReport& rep = reportQueue_[reportTail_];
  rep.hasReport   = true;
  rep.updatedAtMs = millis();
  snprintf(rep.commandId, sizeof(rep.commandId), "%s", commandId);
  snprintf(rep.state, sizeof(rep.state), "%s", state);
  snprintf(rep.reason, sizeof(rep.reason), "%s", reason ? reason : "");

  reportTail_ = (reportTail_ + 1) % Config::CMD_REPORT_QUEUE_CAPACITY;
  ++reportCount_;
}
