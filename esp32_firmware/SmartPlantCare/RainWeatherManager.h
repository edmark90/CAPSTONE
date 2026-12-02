#pragma once
/**
 * @file RainWeatherManager.h
 * @brief Explicit Rain & Weather Integration State Machine (GPIO32 DO + Open-Meteo Forecast).
 *
 * SCENARIOS IMPLEMENTED:
 * - Scenario A (SPLASH_WARNING): Sensor wet (>=3s) + valid fresh forecast < threshold ->
 *   Notify accidental splash once; do NOT suspend irrigation.
 * - Scenario B (RAIN_MONITORING): Valid fresh forecast >= threshold + dry sensor ->
 *   Monitor for physical rain confirmation; notify once; do NOT suspend yet.
 * - Scenario C (RAIN_SUSPENDED): Valid fresh forecast >= threshold AND confirmed wet sensor
 *   (regardless of which condition occurred first!) -> Immediately suspend irrigation, stop active
 *   watering, block new cycles, and notify once.
 * - Scenario D (Recovery): Remain suspended until physical rain sensor is continuously dry for
 *   cfg.dryRecoverMs (default 5 minutes = 300,000 ms). Lower forecast NEVER clears suspension while
 *   wet. Re-wetting resets countdown. After 5 continuous dry minutes, lift suspension (returning to
 *   RAIN_MONITORING if forecast remains >= threshold, or NORMAL otherwise).
 * - Scenario E (OFFLINE_FALLBACK / OFFLINE_RAIN_SUSPENDED): Never treat unavailable/stale weather
 *   as 0%. Allow safe local auto-irrigation while sensor is dry; conservatively suspend when
 *   sustained physical wetness is confirmed while offline.
 * - Reboot Safety: Persists active rain suspension across ESP32 reboots (RTC_NOINIT + NVS) so a
 *   reboot during rainfall NEVER bypasses suspension.
 */

#include <Arduino.h>
#include <Preferences.h>
#include "BuzzerManager.h"
#include "Config.h"
#include "EventNotificationManager.h"
#include "Models.h"
#include "Pins.h"

class RainWeatherManager {
 public:
  void begin(bool wetIsLow = Config::RAIN_WET_IS_LOW);
  void setWetIsLow(bool wetIsLow) { wetIsLow_ = wetIsLow; }
  bool isWetLow() const { return wetIsLow_; }

  // Sample GPIO32 every 200ms and update sustained wet/dry confirmation timers
  void sampleRainSensor(uint32_t nowMs, const RuntimeConfig& cfg);

  // Bench/simulation helper for deterministic physical rain testing
  void injectSimulatedRainWet(bool wet, bool enableSimulation);

  // Update cached Open-Meteo snapshot received from Firebase RTDB /weather or direct fetch
  void updateWeatherSnapshot(bool valid,
                             int probabilityPct,
                             uint64_t fetchedAtEpochMs,
                             uint64_t validUntilEpochMs,
                             uint32_t nowMs,
                             const char* windowLabel = "NEXT 3 H",
                             const char* locationName = nullptr);

  // Evaluate state transitions, recovery timer, and deduplicated notifications.
  // Returns true if a NEW rain suspension just activated on this cycle.
  bool evaluateRainGate(uint32_t nowMs,
                        const RuntimeConfig& cfg,
                        BuzzerManager& buzzer,
                        EventNotificationManager& events);

  const RainGateStatus&  rainStatus() const { return status_; }
  const WeatherSnapshot& weather() const { return weather_; }

  // True if automatic irrigation is allowed by the weather/rain subsystem
  bool isAutoWateringAllowedByWeather(const RuntimeConfig& cfg) const;

  // True if ANY irrigation (manual or automatic) is blocked by active rain suspension
  bool isIrrigationSuspendedByRain(const RuntimeConfig& cfg) const;

 private:
  void loadPersistedSuspension();
  void savePersistedSuspension(bool suspended, bool offlineMode);

  bool            wetIsLow_                = Config::RAIN_WET_IS_LOW;
  uint32_t        lastSampleAtMs_          = 0;
  RainGateStatus  status_;
  WeatherSnapshot weather_;

  bool            forecastAdvisorySent_    = false;
  bool            splashWarningSent_       = false;
  bool            weatherFaultSent_        = false;
  uint32_t        lastWeatherFaultEventMs_ = 0;
  uint32_t        lastAdvisoryEventMs_     = 0;
  DeviceMode      lastEvaluatedMode_       = DeviceMode::OUTDOOR;
  bool            simEnabled_              = false;
  bool            simWet_                  = false;
};
