#pragma once
/**
 * @file IrrigationController.h
 * @brief Locally authoritative 3-zone solenoid + 1 shared pump irrigation state machine
 *        with safe pressure-relief shutdown, reservoir refill waiting/recovery, rain
 *        suspension coordination, RTC brownout reset detection, and rich serial diagnostics.
 */

#include <Arduino.h>
#include <Preferences.h>
#include <string.h>
#include "BuzzerManager.h"
#include "Config.h"
#include "CommandProtocol.h"
#include "EventNotificationManager.h"
#include "Models.h"
#include "RainWeatherManager.h"
#include "RelayController.h"
#include "ReservoirManager.h"
#include "SoilMoistureManager.h"

struct CommandExecutionReport {
  bool     hasReport     = false;
  char     commandId[40] = {0};
  char     state[16]     = {0};
  char     reason[80]    = {0};
  uint32_t updatedAtMs   = 0;
  uint32_t executionDurationMs = 0;
  uint32_t ownershipEpoch = 0;

  bool isTerminal() const {
    return CommandProtocol::isTerminal(state);
  }
};

class IrrigationController {
 public:
  void begin(RelayController* relays,
             SoilMoistureManager* soil,
             ReservoirManager* reservoir,
             RainWeatherManager* rainWeather,
             BuzzerManager* buzzer,
             EventNotificationManager* events,
             OwnershipState bootOwnership);

  // Fast 25ms safety check — preempts everything on emergency/fault/reservoir/rain/runtime
  void serviceSafetyInterlocks(uint32_t nowMs,
                               const RuntimeConfig& cfg,
                               OwnershipState ownershipState);

  // 50ms locally authoritative irrigation state machine advancement
  void advanceStateMachine(uint32_t nowMs,
                           const RuntimeConfig& cfg,
                           OwnershipState ownershipState);

  // Validate and process incoming remote command from Firebase /commandRequests
  void handleCommand(const CommandRequest& cmd,
                     uint32_t nowMs,
                     uint64_t currentEpochMs,
                     uint32_t currentOwnershipEpoch,
                     const RuntimeConfig& cfg,
                     OwnershipState ownershipState);

  void triggerEmergencyStop(const char* reason);
  void setBootId(const char* bootId) { snprintf(bootId_, sizeof(bootId_), "%s", bootId); }
  bool clearEmergencyStop();

  IrrigationState state() const { return state_; }
  bool            isIrrigationCycleActive() const {
    return state_ == IrrigationState::QUEUED ||
           state_ == IrrigationState::OPENING_SELECTED_VALVE ||
           state_ == IrrigationState::PUMP_WATERING ||
           state_ == IrrigationState::PUMP_STOPPING ||
           state_ == IrrigationState::CLOSING_VALVE;
  }
  CropZoneId      activeZone() const { return activeZone_; }
  bool            isActiveRunManual() const { return activeRunIsManual_; }
  bool            isEmergencyStopped() const { return emergencyStopLatched_; }
  bool            isFaultLocked() const { return faultLockoutLatched_; }
  bool            wasBootInterruptedWatering() const { return bootInterruptedWatering_; }
  CropZoneId      bootInterruptedZone() const { return bootInterruptedZone_; }
  bool            consumeMuteBuzzerRequested() {
    const bool v = muteBuzzerRequested_;
    muteBuzzerRequested_ = false;
    return v;
  }
  uint32_t        zoneSoakRemainingMs(CropZoneId zone, uint32_t nowMs) const;
  const char*     lastAbortReason() const { return lastAbortReason_; }
  uint32_t        activePumpElapsedSec(uint32_t nowMs) const;
  uint32_t        activePumpRemainingSec(uint32_t nowMs) const;
  uint32_t        activeTargetDurationSec() const { return currentTargetDurationMs_ / 1000; }

  // Returns non-null restriction summary when non-reservoir safety gates block irrigation
  const char* nonReservoirRestrictionReason(const RuntimeConfig& cfg,
                                            OwnershipState ownershipState) const;

  // True if ALL safety conditions (ownership, loads, emergency, reservoir, rain) currently allow irrigation
  bool areAllSafetyConditionsClear(uint32_t nowMs,
                                   const RuntimeConfig& cfg,
                                   OwnershipState ownershipState) const;

  void setNetworkOnline(bool online);
  void setOwnershipEpoch(uint32_t epoch) { ownershipEpoch_ = epoch; }
  void updateWallClockEpochMs(uint64_t epochMs) { latestKnownEpochMs_ = epochMs; }

  const char* activeCommandId() const { return activeCommandId_; }
  void copyProcessedCommandIds(char outIds[Config::PROCESSED_CMD_RING_SIZE][40]) const {
    memcpy(outIds, processedCmdIds_, sizeof(processedCmdIds_));
  }
  bool hasProcessedCommand(const char* commandId) const { return isCommandAlreadyProcessed(commandId); }
  bool hasPendingCommandReports() const { return reportCount_ > 0; }
  bool peekPendingCommandReport(CommandExecutionReport& outReport) const;
  void popOldestCommandReport();
  bool popPendingCommandReport(CommandExecutionReport& outReport);
  void clearProcessedCommandsForReset();

  bool peekPendingIrrigationHistory(IrrigationHistoryRecord& outRecord) const;
  void popOldestIrrigationHistory();
  void clearIrrigationHistoryQueue();

 private:
  void loadProcessedCommandsFromNvs();
  bool persistStopLatch(bool stopped);
  bool persistProcessedCommandSlot(size_t slotIdx, const char* commandId, size_t nextHead);
  void updateRtcActiveBreadcrumb(bool active, CropZoneId zone, bool isManual);
  void checkRtcInterruptedBreadcrumb();
  void startZoneSoak(CropZoneId zone, uint32_t nowMs);
  void enqueueIrrigationHistory(uint32_t nowMs,
                                CropZoneId zone,
                                bool isManual,
                                bool completed,
                                const char* reason,
                                uint32_t durationMs);
  void abortActiveCycleHard(uint32_t nowMs, const char* eventType, const char* reason);
  void beginSafeAbortStopSequence(uint32_t nowMs, const char* eventType, const char* reason);
  void beginNormalStopSequence(uint32_t nowMs, const char* completionReason);
  IrrigationState determineIdleOrRestrictedState(uint32_t nowMs,
                                                 const RuntimeConfig& cfg,
                                                 OwnershipState ownershipState) const;
  bool isGlobalSafetyOk(uint32_t nowMs,
                        const RuntimeConfig& cfg,
                        OwnershipState ownershipState,
                        bool isManualRequest,
                        char* outRejectReason,
                        size_t reasonLen) const;
  bool isZoneEligibleForAuto(CropZoneId zone,
                             uint32_t nowMs,
                             const RuntimeConfig& cfg) const;
  CropZoneId selectNextEligibleZoneRoundRobin(uint32_t nowMs, const RuntimeConfig& cfg);
  bool isCommandAlreadyProcessed(const char* commandId) const;
  void recordCommandProcessed(const char* commandId);
  void queueCommandReport(const char* commandId, const char* state, const char* reason);

  RelayController*          relays_                   = nullptr;
  SoilMoistureManager*      soil_                     = nullptr;
  ReservoirManager*         reservoir_                = nullptr;
  RainWeatherManager*       rainWeather_              = nullptr;
  BuzzerManager*            buzzer_                   = nullptr;
  EventNotificationManager* events_                   = nullptr;

  IrrigationState           state_                    = IrrigationState::BOOT_SAFE;
  CropZoneId                activeZone_               = CropZoneId::NONE;
  uint8_t                   roundRobinCursor_         = 0;
  bool                      activeRunIsManual_        = false;
  bool                      stoppingDueToAbort_       = false;
  char                      pendingAbortEventType_[32]= {0};
  char                      activeCommandId_[40]      = {0};

  uint32_t                  stateEnteredAtMs_         = 0;
  uint32_t                  pumpStartedAtMs_          = 0;
  uint32_t                  pumpStoppedAtMs_          = 0;
  uint32_t                  lastProgressLogAtMs_      = 0;
  uint64_t                  pumpStartedEpochMs_       = 0;
  uint64_t                  latestKnownEpochMs_       = 0;
  float                     pumpStartMoisturePct_     = NAN;
  bool                      pumpRanThisCycle_         = false;
  bool                      pumpStopRecorded_         = false;
  bool                      muteBuzzerRequested_      = false;
  uint32_t                  currentTargetDurationMs_  = Config::DEFAULT_WATER_PULSE_MS;
  uint32_t                  zoneSoakDurationMs_[3]    = {0, 0, 0};
  uint32_t                  zoneSoakStartMs_[3]       = {0, 0, 0};
  bool                      unknownSoaksAtBoot_       = false;

  bool                      emergencyStopLatched_     = false;
  bool                      faultLockoutLatched_      = false;
  bool                      bootInterruptedWatering_  = false;
  CropZoneId                bootInterruptedZone_      = CropZoneId::NONE;
  char                      lastAbortReason_[80]      = "NONE";
  bool                      networkOnline_            = false;
  uint64_t                  networkReadySinceEpochMs_ = 0;
  char                      bootId_[28]               = {0};
  uint64_t                  activeCommandExpiresAtMs_ = 0;
  uint32_t                  lastActuatorOffAtMs_      = 0;
  uint32_t                  ownershipEpoch_           = 0;

  char                      processedCmdIds_[Config::PROCESSED_CMD_RING_SIZE][40] = {{0}};
  size_t                    processedCmdHead_         = 0;
  CommandExecutionReport    reportQueue_[Config::CMD_REPORT_QUEUE_CAPACITY];
  size_t                    reportHead_               = 0;
  size_t                    reportTail_               = 0;
  size_t                    reportCount_              = 0;

  IrrigationHistoryRecord   irrHistoryQueue_[Config::IRRIGATION_HISTORY_QUEUE_CAPACITY];
  size_t                    irrHistoryHead_           = 0;
  size_t                    irrHistoryTail_           = 0;
  size_t                    irrHistoryCount_          = 0;
  uint32_t                  irrHistorySeq_            = 0;
};
