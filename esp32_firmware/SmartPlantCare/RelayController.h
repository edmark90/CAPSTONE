#pragma once
/**
 * @file RelayController.h
 * @brief Safe 4-channel relay driver for 3 crop solenoid valves and 1 shared water pump.
 *
 * SAFETY GUARANTEES:
 * 1. Preloads inactive output latch BEFORE setting pinMode(OUTPUT) to prevent boot glitches.
 * 2. Strictly prohibits opening more than ONE crop solenoid valve at a time.
 * 3. Pump can NEVER be energized unless exactly ONE valve is open AND physicalLoadsEnabled == true.
 * 4. emergencyAllOff() immediately de-energizes Pump + all 3 Valves in a single synchronous call.
 */

#include <Arduino.h>
#include <atomic>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include "Config.h"
#include "Models.h"
#include "Pins.h"

class RelayController {
 public:
  void begin(bool activeLow = Config::RELAY_ACTIVE_LOW,
             bool loadsEnabled = Config::ENABLE_PHYSICAL_LOAD_OUTPUTS);

  // Immediately forces Pump OFF and all 3 Valves OFF
  void emergencyAllOff(const char* callerTag = nullptr);

  // Enable/disable physical coil actuation (keep false during unloaded bench testing)
  void setPhysicalLoadsEnabled(bool enabled, const char* callerTag = nullptr);
  bool isPhysicalLoadsEnabled() const { return physicalLoadsEnabled_; }

  // Configure active-LOW (default for 4-ch optocoupled boards) vs active-HIGH relay trigger
  void setActiveLow(bool activeLow);
  bool isActiveLow() const { return activeLow_; }

  // Bench diagnostics: test all 4 channels sequentially, or test 1 valve + pump pair together
  void runSequentialPinTest(uint32_t holdMs = 1200);
  void runZonePairTest(CropZoneId zone, uint32_t holdMs = 3000);

  // Open only the specified crop valve (closes any other valve first if different)
  bool openSingleValve(CropZoneId zone, const char* callerTag = nullptr);
  void closeAllValves(const char* callerTag = nullptr);

  // Energize or de-energize the shared pump (refuses to turn ON if no valve is open)
  bool setPump(bool on, const char* callerTag = nullptr, uint32_t durationMs = 0);
  bool startTimedPump(uint32_t durationMs, const char* callerTag = nullptr);
  bool timedPumpStopped() const { return pumpCutoff_.load(); }
  uint32_t timedPumpStoppedAtMs() const { return timedPumpStoppedAtMs_.load(); }

  // Periodic hardware consistency verification (called every 25ms from safety loop)
  bool verifyHardwareConsistency();

  bool isPumpOn() const { return pumpCommandedOn_ && !pumpCutoff_.load(); }
  bool isValveOn(CropZoneId zone) const;
  CropZoneId activeValveZone() const { return valvesCutoff_.load() ? CropZoneId::NONE : activeValve_; }
  uint32_t lastValveOnAtMs() const { return lastValveOnAtMs_; }
  uint32_t lastPumpOnAtMs() const { return lastPumpOnAtMs_; }

 private:
  void writeRelayPin(int pin, bool energize);
  int  valvePinForZone(CropZoneId zone) const;
  static void deadlineCallback(void* context);
  void cancelDeadline();

  esp_timer_handle_t deadlineTimer_ = nullptr;
  portMUX_TYPE deadlineMux_ = portMUX_INITIALIZER_UNLOCKED;
  int64_t pumpDeadlineUs_ = 0;  // guarded by deadlineMux_
  int64_t valveDeadlineUs_ = 0;
  std::atomic<bool> pumpCutoff_{false};
  std::atomic<bool> valvesCutoff_{false};
  std::atomic<uint32_t> timedPumpStoppedAtMs_{0};

  bool       activeLow_            = Config::RELAY_ACTIVE_LOW;
  bool       physicalLoadsEnabled_ = Config::ENABLE_PHYSICAL_LOAD_OUTPUTS;
  bool       pumpCommandedOn_      = false;
  bool       valveOn_[3]           = {false, false, false};
  CropZoneId activeValve_          = CropZoneId::NONE;
  uint32_t   lastValveOnAtMs_      = 0;
  uint32_t   lastPumpOnAtMs_       = 0;
};
