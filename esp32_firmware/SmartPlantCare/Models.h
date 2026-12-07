#pragma once
/**
 * @file Models.h
 * @brief Strongly typed state models, sensor measurements, events, and commands.
 */

#include <Arduino.h>
#include <stdint.h>
#include "Config.h"

enum class CropZoneId : uint8_t {
  TOMATO   = 0,
  CHILI    = 1,
  EGGPLANT = 2,
  NONE     = 255
};

inline const char* cropZoneSlug(CropZoneId zone) {
  switch (zone) {
    case CropZoneId::TOMATO:   return "tomato";
    case CropZoneId::CHILI:    return "chili";
    case CropZoneId::EGGPLANT: return "eggplant";
    default:                   return "none";
  }
}

inline const char* cropZoneDisplayName(CropZoneId zone) {
  switch (zone) {
    case CropZoneId::TOMATO:   return "TOMATO";
    case CropZoneId::CHILI:    return "CHILI";
    case CropZoneId::EGGPLANT: return "EGGPLANT";
    default:                   return "NONE";
  }
}

inline const char* cropZoneTitleName(CropZoneId zone) {
  switch (zone) {
    case CropZoneId::TOMATO:   return "Tomato";
    case CropZoneId::CHILI:    return "Chili";
    case CropZoneId::EGGPLANT: return "Eggplant";
    default:                   return "None";
  }
}

enum class DeviceMode : uint8_t {
  OUTDOOR = 0,
  INDOOR  = 1
};

enum class OwnershipState : uint8_t {
  UNCLAIMED     = 0,
  CLAIM_PENDING = 1,
  OWNED         = 2,
  RESET_PENDING = 3
};

enum class RainSensorState : uint8_t {
  DRY             = 0,
  WET_UNCONFIRMED = 1,
  WET_CONFIRMED   = 2,
  FAULT           = 3
};

enum class RainIntegrationState : uint8_t {
  NORMAL                 = 0,
  SPLASH_WARNING         = 1,  // Scenario A: sensor wet + valid forecast < threshold
  RAIN_MONITORING        = 2,  // Scenario B: valid forecast >= threshold + dry sensor
  RAIN_SUSPENDED         = 3,  // Scenario C/D: confirmed rain suspension (recovers after 5m continuous dry)
  OFFLINE_FALLBACK       = 4,  // Scenario E: weather unavailable/stale + dry sensor (local auto allowed)
  OFFLINE_RAIN_SUSPENDED = 5   // Scenario E: weather unavailable/stale + sustained wet sensor
};

inline const char* rainIntegrationStateString(RainIntegrationState st) {
  switch (st) {
    case RainIntegrationState::NORMAL:                 return "NORMAL";
    case RainIntegrationState::SPLASH_WARNING:         return "SPLASH_WARNING";
    case RainIntegrationState::RAIN_MONITORING:        return "RAIN_MONITORING";
    case RainIntegrationState::RAIN_SUSPENDED:         return "RAIN_SUSPENDED";
    case RainIntegrationState::OFFLINE_FALLBACK:       return "OFFLINE_FALLBACK";
    case RainIntegrationState::OFFLINE_RAIN_SUSPENDED: return "OFFLINE_RAIN_SUSPENDED";
    default:                                           return "NORMAL";
  }
}

enum class ReservoirLevelState : uint8_t {
  NORMAL       = 0,
  LOW_WATER    = 1,
  CRITICAL     = 2,
  EMPTY        = 3,
  SENSOR_FAULT = 4
};

inline const char* reservoirStateString(ReservoirLevelState st) {
  switch (st) {
    case ReservoirLevelState::NORMAL:       return "NORMAL";
    case ReservoirLevelState::LOW_WATER:    return "LOW";
    case ReservoirLevelState::CRITICAL:     return "CRITICAL";
    case ReservoirLevelState::EMPTY:        return "EMPTY";
    case ReservoirLevelState::SENSOR_FAULT: return "SENSOR_ERROR";
    default:                                return "UNKNOWN";
  }
}

enum class ReservoirSystemState : uint8_t {
  SENSOR_FAULT       = 0,  // Uninitialized, disconnected, or >=3 invalid echo cycles
  NORMAL             = 1,  // Water available (> lowPct, or >= recoverPct after refill)
  LOW_WATER          = 2,  // Warning band (<= 20% & > 10%): safe to finish pulse, refill soon
  EMPTY              = 3,  // Confirmed empty/critical cutoff (manual disabled)
  WAITING_FOR_REFILL = 4,  // Auto mode enabled while confirmed empty (waiting for >=30% refill)
  REFILL_CONFIRMED   = 5   // Confirmed sufficient refill (>=3 consecutive valid samples >=30%)
};

inline const char* reservoirSysStateString(ReservoirSystemState st) {
  switch (st) {
    case ReservoirSystemState::NORMAL:             return "NORMAL";
    case ReservoirSystemState::LOW_WATER:          return "LOW_WATER";
    case ReservoirSystemState::EMPTY:              return "EMPTY";
    case ReservoirSystemState::WAITING_FOR_REFILL: return "WAITING_FOR_REFILL";
    case ReservoirSystemState::REFILL_CONFIRMED:   return "REFILL_CONFIRMED";
    case ReservoirSystemState::SENSOR_FAULT:
    default:                                       return "SENSOR_FAULT";
  }
}

enum class IrrigationState : uint8_t {
  BOOT_SAFE              = 0,
  SELF_TEST              = 1,
  IDLE_MONITORING        = 2,
  QUEUED                 = 3,
  OPENING_SELECTED_VALVE = 4,
  PUMP_WATERING          = 5,
  PUMP_STOPPING          = 6,
  CLOSING_VALVE          = 7,
  SOAK_SETTLE            = 8,
  SUSPENDED_RAIN         = 9,
  FAULT_LOCKOUT          = 10,
  WAITING_FOR_REFILL     = 11
};

inline const char* irrigationStateString(IrrigationState st) {
  switch (st) {
    case IrrigationState::BOOT_SAFE:              return "BOOT_SAFE";
    case IrrigationState::SELF_TEST:              return "SELF_TEST";
    case IrrigationState::IDLE_MONITORING:        return "IDLE";
    case IrrigationState::QUEUED:                 return "QUEUED";
    case IrrigationState::OPENING_SELECTED_VALVE: return "OPEN_VALVE";
    case IrrigationState::PUMP_WATERING:          return "WATERING";
    case IrrigationState::PUMP_STOPPING:          return "STOP_PUMP";
    case IrrigationState::CLOSING_VALVE:          return "CLOSE_VALVE";
    case IrrigationState::SOAK_SETTLE:            return "SOAK_WAIT";
    case IrrigationState::SUSPENDED_RAIN:         return "RAIN_PAUSED";
    case IrrigationState::FAULT_LOCKOUT:          return "FAULT_LOCK";
    case IrrigationState::WAITING_FOR_REFILL:     return "WAIT_REFILL";
    default:                                      return "UNKNOWN";
  }
}

enum class EnvBand : uint8_t {
  NORMAL   = 0,
  LOW_VAL  = 1,
  HIGH_VAL = 2,
  INVALID  = 3
};

inline const char* envBandShort(EnvBand b) {
  switch (b) {
    case EnvBand::NORMAL:   return "NORMAL";
    case EnvBand::LOW_VAL:  return "LOW";
    case EnvBand::HIGH_VAL: return "HIGH";
    default:                return "ERR";
  }
}

struct EnvironmentReading {
  float    temperatureC      = NAN;
  float    humidityRh        = NAN;
  bool     dhtValid          = false;
  uint32_t dhtSampledAtMs    = 0;
  uint8_t  dhtFailStreak     = 0;
  EnvBand  tempBand          = EnvBand::INVALID;
  EnvBand  humidityBand      = EnvBand::INVALID;

  int      ldrRaw            = 0;
  float    brightnessPct     = NAN;  // Relative brightness index %, NOT lux
  bool     lightValid        = false;
  uint32_t lightSampledAtMs  = 0;
  uint8_t  lightFailStreak   = 0;
  EnvBand  lightBand         = EnvBand::INVALID;
};

struct SoilZoneConfig {
  bool     enabled           = true;
  int      dryRaw            = Config::DEFAULT_SOIL_DRY_RAW;
  int      wetRaw            = Config::DEFAULT_SOIL_WET_RAW;
  float    startThresholdPct = 35.0f;
  float    stopThresholdPct  = 55.0f;
  uint32_t pulseDurationMs   = Config::DEFAULT_WATER_PULSE_MS;
  uint32_t maxPumpOnMs       = Config::DEFAULT_MAX_ZONE_PUMP_ON_MS;
  uint32_t soakSettleMs      = Config::DEFAULT_SOAK_SETTLE_MS;
  uint32_t cooldownMs        = Config::DEFAULT_ZONE_COOLDOWN_MS;
};

struct SoilZoneStatus {
  int      rawAdc            = 0;
  float    moisturePct       = NAN;
  bool     valid             = false;
  bool     needsWater        = false;
  uint32_t sampledAtMs       = 0;
  uint32_t lastWateredAtMs   = 0;
  uint8_t  faultStreak       = 0;
  uint8_t  aboveStopStreak   = 0;
};

struct ReservoirReading {
  float                airGapInches       = NAN;  // Distance from top sensor face to water surface
  float                waterLevelPct      = NAN;  // 0-100% computed from calibrated empty/full gaps
  bool                 valid              = false;
  bool                 everValid          = false;
  ReservoirLevelState  state              = ReservoirLevelState::SENSOR_FAULT;
  ReservoirSystemState sysState           = ReservoirSystemState::SENSOR_FAULT;
  bool                 waitingForRefill   = false;
  bool                 refillConfirmed    = false;
  uint32_t             sampledAtMs        = 0;
  uint32_t             lastValidSampleMs  = 0;
  uint32_t             emptyEpisodeId     = 0;
  uint32_t             emptyDurationSec   = 0;
  uint8_t              failStreak         = 0;
  uint8_t              refillValidStreak  = 0;
};

struct WeatherSnapshot {
  bool     valid              = false;
  bool     fresh              = false;
  int      probabilityPct     = -1;
  uint64_t fetchedAtEpochMs   = 0;
  uint64_t validUntilEpochMs  = 0;
  uint32_t receivedAtUptimeMs = 0;
  char     windowLabel[24]    = "NEXT 3 H";
  char     locationName[48]   = "";
};

struct RainGateStatus {
  bool                 rawWet                  = false;
  bool                 sensorValid             = true;
  RainSensorState      sensorState             = RainSensorState::DRY;
  RainIntegrationState integrationState        = RainIntegrationState::NORMAL;
  uint32_t             wetDurationMs           = 0;
  uint32_t             dryDurationMs           = 0;
  uint32_t             recoveryRemainingSec    = 0;
  bool                 wetConfirmed            = false;
  bool                 dryRecovered            = true;
  bool                 weatherMetBeforeWet     = false;
  bool                 accidentalWet           = false;
  bool                 rainSuspensionLatched   = false;
  bool                 offlineRainSuspended    = false;
  bool                 forecastAdvisoryActive  = false;
  bool                 weatherUnavailableFault = false;
};

struct RuntimeConfig {
  DeviceMode     mode                      = DeviceMode::OUTDOOR;
  bool           autoIrrigationEnabled     = true;   // true = Automatic, false = Manual Only
  int            rainThresholdPct          = Config::DEFAULT_RAIN_PROB_THRESHOLD_PCT;
  bool           rainWetIsLow              = Config::RAIN_WET_IS_LOW;
  uint32_t       wetConfirmMs              = Config::DEFAULT_RAIN_WET_CONFIRM_MS;
  uint32_t       dryRecoverMs              = Config::DEFAULT_RAIN_DRY_RECOVER_MS;
  float          reservoirFullGapIn        = Config::DEFAULT_RESERVOIR_FULL_GAP_IN;
  float          reservoirEmptyGapIn       = Config::DEFAULT_RESERVOIR_EMPTY_GAP_IN;
  float          reservoirLowPct           = Config::DEFAULT_RESERVOIR_LOW_PCT;
  float          reservoirCriticalPct      = Config::DEFAULT_RESERVOIR_CRITICAL_PCT;
  float          reservoirRecoverPct       = Config::DEFAULT_RESERVOIR_RECOVER_PCT;
  uint32_t       reservoirFirstReminderMs  = Config::RESERVOIR_FIRST_REMINDER_MS;
  uint32_t       reservoirRepeatReminderMs = Config::RESERVOIR_REPEAT_REMINDER_MS;
  float          tempHighC                 = Config::DEFAULT_TEMP_HIGH_C;
  float          tempHighRearmC            = Config::DEFAULT_TEMP_HIGH_REARM_C;
  float          tempLowC                  = Config::DEFAULT_TEMP_LOW_C;
  float          tempLowRearmC             = Config::DEFAULT_TEMP_LOW_REARM_C;
  bool           enableTempLowAlert        = Config::DEFAULT_ENABLE_TEMP_LOW_ALERT;
  float          humLowRh                  = Config::DEFAULT_HUM_LOW_RH;
  float          humLowRearmRh             = Config::DEFAULT_HUM_LOW_REARM_RH;
  float          humHighRh                 = Config::DEFAULT_HUM_HIGH_RH;
  float          humHighRearmRh            = Config::DEFAULT_HUM_HIGH_REARM_RH;
  bool           enableHumHighAlert        = Config::DEFAULT_ENABLE_HUM_HIGH_ALERT;
  int            ldrDarkRaw                = Config::DEFAULT_LDR_DARK_RAW;
  int            ldrBrightRaw              = Config::DEFAULT_LDR_BRIGHT_RAW;
  float          lightHighPct              = Config::DEFAULT_LIGHT_HIGH_PCT;
  float          lightHighRearmPct         = Config::DEFAULT_LIGHT_HIGH_REARM_PCT;
  float          lightLowPct               = Config::DEFAULT_LIGHT_LOW_PCT;
  float          lightLowRearmPct          = Config::DEFAULT_LIGHT_LOW_REARM_PCT;
  bool           buzzerMuted               = false;
  bool           physicalLoadsEnabled      = Config::ENABLE_PHYSICAL_LOAD_OUTPUTS;
  uint32_t       configVersion             = 1;
  SoilZoneConfig zones[3];

  RuntimeConfig() {
    zones[0].startThresholdPct = Config::DEFAULT_TOMATO_START_PCT;
    zones[0].stopThresholdPct  = Config::DEFAULT_TOMATO_STOP_PCT;
    zones[1].startThresholdPct = Config::DEFAULT_CHILI_START_PCT;
    zones[1].stopThresholdPct  = Config::DEFAULT_CHILI_STOP_PCT;
    zones[2].startThresholdPct = Config::DEFAULT_EGGPLANT_START_PCT;
    zones[2].stopThresholdPct  = Config::DEFAULT_EGGPLANT_STOP_PCT;
  }
};

enum class EventSeverity : uint8_t {
  INFO     = 0,
  WARNING  = 1,
  CRITICAL = 2
};

inline const char* severityToString(EventSeverity sev) {
  switch (sev) {
    case EventSeverity::INFO:     return "info";
    case EventSeverity::WARNING:  return "warning";
    case EventSeverity::CRITICAL: return "critical";
    default:                      return "info";
  }
}

struct DeviceEventRecord {
  bool          occupied       = false;
  char          eventId[48]    = {0};
  char          type[32]       = {0};
  EventSeverity severity       = EventSeverity::INFO;
  char          title[48]      = {0};
  char          message[144]   = {0};
  char          crop[12]       = {0};
  char          dedupeKey[56]  = {0};
  float         primaryValue   = NAN;
  uint32_t      createdAtMs    = 0;
  uint32_t      ownershipEpoch = 0;
};

enum class CommandType : uint8_t {
  NONE            = 0,
  WATER_CROP      = 1,
  STOP_WATERING   = 2,
  CLEAR_EMERGENCY = 3,
  MUTE_BUZZER     = 4
};

struct CommandRequest {
  bool        valid          = false;
  char        commandId[40]  = {0};
  CommandType type           = CommandType::NONE;
  CropZoneId  crop           = CropZoneId::NONE;
  uint32_t    durationMs     = Config::DEFAULT_WATER_PULSE_MS;
  uint32_t    ownershipEpoch = 0;
  uint64_t    createdAtMs    = 0;
  uint64_t    expiresAtMs    = 0;
  uint8_t     protocolVersion = 0;
  char        expectedBootId[28] = {0};
};

struct DiagnosticsMetrics {
  uint32_t freeHeapBytes           = 0;
  uint32_t minFreeHeapBytes        = 0;
  uint32_t maxSafetyLoopDeltaMs    = 0;
  uint32_t lastSafetyCheckMs       = 0;
  uint32_t wifiReconnectCount      = 0;
  uint32_t firebaseSyncSuccessCnt  = 0;
  uint32_t firebaseSyncFailCnt     = 0;
  uint32_t droppedEventCount       = 0;
  int8_t   wifiRssiDbm             = 0;
  int      resetReasonCode         = 0;
  char     resetReasonStr[20]      = "UNKNOWN";
  bool     bootInterruptedWatering = false;
};

struct IrrigationHistoryRecord {
  bool     occupied          = false;
  char     irrigationId[48]  = {0};
  char     crop[12]          = {0};
  bool     isManual          = false;
  bool     completed         = true;
  char     reason[64]        = {0};
  uint32_t startedAtUptimeMs = 0;
  uint32_t endedAtUptimeMs   = 0;
  uint64_t startedAtEpochMs  = 0;
  uint64_t endedAtEpochMs    = 0;
  uint32_t durationMs        = 0;
  uint16_t minuteOfDay       = 0;
  float    startMoisturePct  = NAN;
  float    endMoisturePct    = NAN;
  bool     recordedOffline   = false;
  uint32_t ownershipEpoch    = 0;
};

struct MinuteSensorAccumulator {
  uint64_t firstSeenAtEpochMs   = 0;
  uint64_t lastSeenAtEpochMs    = 0;
  float    tomatoSum            = 0.0f;
  float    chiliSum             = 0.0f;
  float    eggplantSum          = 0.0f;
  float    tempSum              = 0.0f;
  float    humSum               = 0.0f;
  float    lightSum             = 0.0f;
  float    reservoirPctSum      = 0.0f;
  float    reservoirGapSum      = 0.0f;
  uint32_t rainProbSum          = 0;
  uint16_t minuteOfDay          = 0;
  uint16_t sampleCount          = 0;
  uint8_t  tomatoCnt            = 0;
  uint8_t  chiliCnt             = 0;
  uint8_t  eggplantCnt          = 0;
  uint8_t  tempCnt              = 0;
  uint8_t  humCnt               = 0;
  uint8_t  lightCnt             = 0;
  uint8_t  reservoirCnt         = 0;
  uint8_t  rainProbCnt          = 0;
  uint8_t  rainWetSamples       = 0;
  bool     rainRawWetAny        = false;
  bool     rainWetConfirmedAny  = false;
  bool     rainSuspendedAny     = false;
  ReservoirLevelState reservoirState = ReservoirLevelState::SENSOR_FAULT;

  void reset(uint16_t nextMinuteOfDay = 0) {
    firstSeenAtEpochMs  = 0;
    lastSeenAtEpochMs   = 0;
    tomatoSum           = 0.0f;
    chiliSum            = 0.0f;
    eggplantSum         = 0.0f;
    tempSum             = 0.0f;
    humSum              = 0.0f;
    lightSum            = 0.0f;
    reservoirPctSum     = 0.0f;
    reservoirGapSum     = 0.0f;
    rainProbSum         = 0;
    minuteOfDay         = nextMinuteOfDay;
    sampleCount         = 0;
    tomatoCnt           = 0;
    chiliCnt            = 0;
    eggplantCnt         = 0;
    tempCnt             = 0;
    humCnt              = 0;
    lightCnt            = 0;
    reservoirCnt        = 0;
    rainProbCnt         = 0;
    rainWetSamples      = 0;
    rainRawWetAny       = false;
    rainWetConfirmedAny = false;
    rainSuspendedAny    = false;
    reservoirState      = ReservoirLevelState::SENSOR_FAULT;
  }
};

struct HourlySensorAccumulator {
  uint64_t firstSeenAtEpochMs    = 0;
  uint64_t lastSeenAtEpochMs     = 0;
  // Group equally aligned fields to avoid padding between sums and counters.
  // This is an internal accumulator, never persisted or sent as a binary struct.
  double   tomatoSum             = 0.0;
  double   chiliSum              = 0.0;
  double   eggplantSum           = 0.0;
  double   tempSum               = 0.0;
  double   humSum                = 0.0;
  double   lightSum              = 0.0;
  double   reservoirPctSum       = 0.0;
  double   reservoirGapSum       = 0.0;
  double   rainProbSum           = 0.0;

  uint16_t sampleCount           = 0;
  uint16_t rainWetSamples        = 0;
  uint16_t rainSuspendedSamples  = 0;
  uint16_t tomatoCnt             = 0;
  uint16_t chiliCnt              = 0;
  uint16_t eggplantCnt           = 0;
  uint16_t tempCnt               = 0;
  uint16_t humCnt                = 0;
  uint16_t lightCnt              = 0;
  uint16_t reservoirCnt          = 0;
  uint16_t rainProbCnt           = 0;

  void reset() {
    firstSeenAtEpochMs   = 0;
    lastSeenAtEpochMs    = 0;
    sampleCount          = 0;
    rainWetSamples       = 0;
    rainSuspendedSamples = 0;
    tomatoSum            = 0.0;
    tomatoCnt            = 0;
    chiliSum             = 0.0;
    chiliCnt             = 0;
    eggplantSum          = 0.0;
    eggplantCnt          = 0;
    tempSum              = 0.0;
    tempCnt              = 0;
    humSum               = 0.0;
    humCnt               = 0;
    lightSum             = 0.0;
    lightCnt             = 0;
    reservoirPctSum      = 0.0;
    reservoirGapSum      = 0.0;
    reservoirCnt         = 0;
    rainProbSum          = 0.0;
    rainProbCnt          = 0;
  }
};
