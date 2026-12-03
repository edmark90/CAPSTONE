#pragma once
/**
 * @file ReservoirManager.h
 * @brief Intelligent 7-inch ultrasonic water reservoir manager (TRIG=GPIO16, ECHO=GPIO17)
 *        with transient-echo tolerance, separate depletion/refill hysteresis, sensor-fault
 *        isolation, and authoritative empty/reminder/refill notification lifecycle.
 */

#include <Arduino.h>
#include <Preferences.h>
#include "BuzzerManager.h"
#include "Config.h"
#include "EventNotificationManager.h"
#include "Models.h"
#include "Pins.h"

class ReservoirManager {
 public:
  void begin();

  // Non-blocking single ultrasonic ping (>=100ms acoustic settle between pings; <=4ms max block).
  void serviceUltrasonicPing(uint32_t nowMs);

  // Seed initial rolling median buffer once during setup() with >=60ms acoustic settle spacing.
  void seedInitialPings();

  // Sample ultrasonic sensor, filter transients, manage refill hysteresis & reminder schedule.
  // `otherRestrictionReason`: non-null string (e.g. "active rain suspension") when another safety
  // gate is blocking irrigation so RESERVOIR_REFILLED never falsely claims irrigation is available.
  // Returns true if reservoir currently blocks irrigation (EMPTY, WAITING_FOR_REFILL, or SENSOR_FAULT).
  bool sampleAndEvaluate(uint32_t nowMs,
                         const RuntimeConfig& cfg,
                         BuzzerManager& buzzer,
                         EventNotificationManager& events,
                         const char* otherRestrictionReason = nullptr);

  // bench/simulation helper for deterministic testing without physical water movement
  void injectSimulatedAirGapInches(float simulatedGapInches, bool enableSimulation);

  const ReservoirReading& reading() const { return reading_; }

  // Requires initialized, valid, fresh (<=12s) reading AND not in EMPTY / WAITING_FOR_REFILL / SENSOR_FAULT
  bool isPumpAllowed(uint32_t nowMs) const;

  bool isConfirmedEmpty() const { return emptyLatched_ && !sensorFaultLatched_; }
  bool isSensorFault() const { return sensorFaultLatched_ || !reading_.everValid; }

  // User-facing rejection/lock reason for logs and command responses
  const char* blockReason(uint32_t nowMs) const;

 private:
  float measureSingleAirGapInches() const;
  float measureMedianAirGapInches() const;
  float computeWaterPercent(float gapIn, float fullGapIn, float emptyGapIn) const;
  void  loadPersistedEmptyState();
  void  savePersistedEmptyState(bool emptyActive, uint32_t episodeId);
  void  serviceEmptyReminderSchedule(uint32_t nowMs,
                                     const RuntimeConfig& cfg,
                                     EventNotificationManager& events);

  ReservoirReading    reading_;
  uint32_t            lowSinceMs_              = 0;
  uint32_t            refillBannerUntilMs_     = 0;
  uint32_t            emptyEpisodeStartMs_     = 0;
  uint32_t            lastReminderSentAtMs_    = 0;
  uint32_t            lastFaultEventMs_        = 0;
  uint16_t            remindersSentInEpisode_  = 0;
  uint8_t             emptyConfirmStreak_      = 0;
  uint8_t             validStreak_             = 0;
  bool                emptyLatched_            = false;
  bool                sensorFaultLatched_      = true;   // Locked until first valid measurement
  bool                immediateEmptyEventSent_ = false;
  bool                lowEventSent_            = false;
  bool                faultEventSent_          = false;
  bool                simEnabled_              = false;
  float               simAirGapInches_         = NAN;

  // Non-blocking 5-sample rolling acoustic ping buffer (1 ping per >=100ms -> zero tank echo interference)
  static constexpr uint8_t PING_RING_SIZE      = 5;
  float               pingRing_[PING_RING_SIZE] = {NAN, NAN, NAN, NAN, NAN};
  uint32_t            pingTsMs_[PING_RING_SIZE] = {0, 0, 0, 0, 0};
  uint8_t             pingWriteIdx_            = 0;
  uint32_t            lastPingAtMs_            = 0;
};
