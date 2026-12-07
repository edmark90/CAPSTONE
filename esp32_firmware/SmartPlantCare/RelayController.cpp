#include "RelayController.h"
#include <driver/gpio.h>

void RelayController::begin(bool activeLow, bool loadsEnabled) {
  activeLow_            = activeLow;
  physicalLoadsEnabled_ = loadsEnabled;

  const int inactiveLevel = activeLow_ ? HIGH : LOW;
  const int pins[4] = {
      Pins::RELAY_TOMATO_IN1,
      Pins::RELAY_CHILI_IN2,
      Pins::RELAY_EGGPLANT_IN3,
      Pins::RELAY_PUMP_IN4
  };

  // Detach GPIO25/26/27 from DAC/RTC/ADC2 muxing, set max push-pull drive strength (40mA),
  // and preload inactive latch BEFORE switching to OUTPUT so active-LOW relays stay OFF at boot.
  for (int pin : pins) {
    gpio_reset_pin(static_cast<gpio_num_t>(pin));
    digitalWrite(pin, inactiveLevel);
    pinMode(pin, OUTPUT);
    gpio_set_drive_capability(static_cast<gpio_num_t>(pin), GPIO_DRIVE_CAP_3);
    digitalWrite(pin, inactiveLevel);
  }

  pumpCommandedOn_ = false;
  valveOn_[0]      = false;
  valveOn_[1]      = false;
  valveOn_[2]      = false;
  activeValve_     = CropZoneId::NONE;
  if (!deadlineTimer_) {
    esp_timer_create_args_t args = {};
    args.callback = &RelayController::deadlineCallback;
    args.arg = this;
    args.name = "pump-off";
    esp_timer_create(&args, &deadlineTimer_);
  }
}

void RelayController::emergencyAllOff(const char* callerTag) {
  cancelDeadline();
  const bool anyWasOn = pumpCommandedOn_ || valveOn_[0] || valveOn_[1] || valveOn_[2];
  const uint32_t nowMs = millis();
  const uint32_t pumpRanMs = pumpCommandedOn_ ? uint32_t(nowMs - lastPumpOnAtMs_) : 0UL;
  const CropZoneId prevZone = activeValve_;

  // Always de-energize pump FIRST, then all three valves
  writeRelayPin(Pins::RELAY_PUMP_IN4, false);
  writeRelayPin(Pins::RELAY_TOMATO_IN1, false);
  writeRelayPin(Pins::RELAY_CHILI_IN2, false);
  writeRelayPin(Pins::RELAY_EGGPLANT_IN3, false);

  pumpCommandedOn_ = false;
  valveOn_[0]      = false;
  valveOn_[1]      = false;
  valveOn_[2]      = false;
  activeValve_     = CropZoneId::NONE;

  if (anyWasOn) {
    Serial.printf("[RELAY-DIAG] ALL_OFF t=%lu ms caller=%s prevZone=%s pumpRan=%lu ms\n",
                  static_cast<unsigned long>(nowMs),
                  callerTag ? callerTag : "unspecified",
                  cropZoneDisplayName(prevZone),
                  static_cast<unsigned long>(pumpRanMs));
  }
}

void RelayController::setPhysicalLoadsEnabled(bool enabled, const char* callerTag) {
  if (!enabled) {
    emergencyAllOff(callerTag ? callerTag : "setPhysicalLoadsEnabled(false)");
  }
  physicalLoadsEnabled_ = enabled;
}

bool RelayController::openSingleValve(CropZoneId zone, const char* callerTag) {
  if (zone == CropZoneId::NONE) {
    closeAllValves(callerTag ? callerTag : "openSingleValve(NONE)");
    return false;
  }

  const uint8_t idx = static_cast<uint8_t>(zone);
  if (idx > 2) {
    emergencyAllOff("openSingleValve(invalidIdx)");
    return false;
  }

  // If switching zones while pump is somehow on, force pump off first
  if (pumpCommandedOn_ && activeValve_ != zone) {
    writeRelayPin(Pins::RELAY_PUMP_IN4, false);
    pumpCommandedOn_ = false;
  }

  // Ensure all other crop valves are OFF before opening the selected valve
  for (uint8_t i = 0; i < 3; ++i) {
    if (i != idx) {
      writeRelayPin(valvePinForZone(static_cast<CropZoneId>(i)), false);
      valveOn_[i] = false;
    }
  }

  const int valvePin = valvePinForZone(zone);
  const uint32_t nowMs = millis();
  // A new cycle is admitted only after the previous one has closed all outputs.
  pumpCutoff_ = false;
  valvesCutoff_ = false;
  writeRelayPin(valvePin, physicalLoadsEnabled_);
  valveOn_[idx]    = true;
  activeValve_     = zone;
  lastValveOnAtMs_ = nowMs;
  Serial.printf("[RELAY-DIAG] VALVE_ON t=%lu ms zone=%s gpio=%d level=%s loads=%s caller=%s\n",
                static_cast<unsigned long>(nowMs),
                cropZoneDisplayName(zone),
                valvePin,
                (physicalLoadsEnabled_ ? (activeLow_ ? "LOW(ON)" : "HIGH(ON)") : "OFF(BENCH_SAFE)"),
                physicalLoadsEnabled_ ? "YES" : "NO",
                callerTag ? callerTag : "unspecified");
  return true;
}

void RelayController::closeAllValves(const char* callerTag) {
  cancelDeadline();
  const bool anyWasOpen = (valveOn_[0] || valveOn_[1] || valveOn_[2] || pumpCommandedOn_);
  const uint32_t nowMs = millis();
  const uint32_t valveOpenMs = (activeValve_ != CropZoneId::NONE) ? uint32_t(nowMs - lastValveOnAtMs_) : 0UL;
  const CropZoneId prevZone = activeValve_;
  // Never leave pump running against closed valves
  if (pumpCommandedOn_) {
    writeRelayPin(Pins::RELAY_PUMP_IN4, false);
    pumpCommandedOn_ = false;
  }
  writeRelayPin(Pins::RELAY_TOMATO_IN1, false);
  writeRelayPin(Pins::RELAY_CHILI_IN2, false);
  writeRelayPin(Pins::RELAY_EGGPLANT_IN3, false);

  valveOn_[0]  = false;
  valveOn_[1]  = false;
  valveOn_[2]  = false;
  activeValve_ = CropZoneId::NONE;
  if (anyWasOpen) {
    Serial.printf("[RELAY-DIAG] VALVES_OFF t=%lu ms prevZone=%s openDur=%lu ms caller=%s\n",
                  static_cast<unsigned long>(nowMs),
                  cropZoneDisplayName(prevZone),
                  static_cast<unsigned long>(valveOpenMs),
                  callerTag ? callerTag : "unspecified");
  }
}

bool RelayController::setPump(bool on, const char* callerTag, uint32_t durationMs) {
  const uint32_t nowMs = millis();
  if (!on) {
    const bool wasOn = pumpCommandedOn_;
    const uint32_t stoppedAt = pumpCutoff_.load() ? timedPumpStoppedAtMs_.load() : nowMs;
    const uint32_t ranMs = wasOn ? uint32_t(stoppedAt - lastPumpOnAtMs_) : 0UL;
    writeRelayPin(Pins::RELAY_PUMP_IN4, false);
    pumpCommandedOn_ = false;
    if (wasOn) {
      Serial.printf("[RELAY-DIAG] PUMP_OFF t=%lu ms gpio=%d actualPumpMs=%lu caller=%s (valve holds 250ms)\n",
                    static_cast<unsigned long>(nowMs),
                    Pins::RELAY_PUMP_IN4,
                    static_cast<unsigned long>(ranMs),
                    callerTag ? callerTag : "unspecified");
    }
    return true;
  }

  // Refuse to start pump unless exactly ONE valve is open
  uint8_t openCount = 0;
  for (uint8_t i = 0; i < 3; ++i) {
    if (valveOn_[i]) ++openCount;
  }
  if (openCount != 1 || activeValve_ == CropZoneId::NONE) {
    emergencyAllOff("setPump(true):noSingleValveOpen");
    return false;
  }

  // Explicitly assert BOTH the selected crop solenoid valve AND the shared water pump ON together!
  const int activeValvePin = valvePinForZone(activeValve_);
  writeRelayPin(activeValvePin, physicalLoadsEnabled_);
  writeRelayPin(Pins::RELAY_PUMP_IN4, physicalLoadsEnabled_);
  const int64_t pumpOnUs = esp_timer_get_time();
  pumpCommandedOn_ = true;
  lastPumpOnAtMs_  = millis();
  if (durationMs > 0) {
    portENTER_CRITICAL(&deadlineMux_);
    pumpDeadlineUs_ = pumpOnUs + uint64_t(durationMs) * 1000ULL;
    valveDeadlineUs_ = 0;
    portEXIT_CRITICAL(&deadlineMux_);
    const int64_t remainingUs = pumpOnUs + uint64_t(durationMs) * 1000ULL - esp_timer_get_time();
    // Arm before any serial logging; failure leaves every output OFF.
    if (remainingUs <= 0 || esp_timer_start_once(deadlineTimer_, remainingUs) != ESP_OK) {
      emergencyAllOff("timerStartFailed");
      return false;
    }
  }
  Serial.printf("[RELAY-DIAG] PUMP_ON t=%lu ms zone=%s valveGpio=%d pumpGpio=%d level=%s loads=%s caller=%s\n",
                static_cast<unsigned long>(nowMs),
                cropZoneDisplayName(activeValve_),
                activeValvePin,
                Pins::RELAY_PUMP_IN4,
                activeLow_ ? "LOW(ON)" : "HIGH(ON)",
                physicalLoadsEnabled_ ? "YES" : "NO",
                callerTag ? callerTag : "unspecified");
  return true;
}

void RelayController::setActiveLow(bool activeLow) {
  emergencyAllOff();
  activeLow_ = activeLow;
  const int inactiveLevel = activeLow_ ? HIGH : LOW;
  const int pins[4] = {
      Pins::RELAY_TOMATO_IN1,
      Pins::RELAY_CHILI_IN2,
      Pins::RELAY_EGGPLANT_IN3,
      Pins::RELAY_PUMP_IN4
  };
  for (int pin : pins) {
    digitalWrite(pin, inactiveLevel);
  }
  Serial.printf("[RELAY] Polarity set to %s (ON=%s, OFF=%s)\n",
                activeLow_ ? "ACTIVE-LOW" : "ACTIVE-HIGH",
                activeLow_ ? "LOW (0V)" : "HIGH (3.3V)",
                activeLow_ ? "HIGH (3.3V)" : "LOW (0V)");
}

void RelayController::runSequentialPinTest(uint32_t holdMs) {
  const bool prevLoadsEnabled = physicalLoadsEnabled_;
  emergencyAllOff();
  physicalLoadsEnabled_ = true;
  const int valvePins[3] = {
      Pins::RELAY_TOMATO_IN1,
      Pins::RELAY_CHILI_IN2,
      Pins::RELAY_EGGPLANT_IN3
  };
  const char* valveLabels[3] = {
      "IN1 Tomato Valve (GPIO25)",
      "IN2 Chili Valve (GPIO26)",
      "IN3 Eggplant Valve (GPIO27)"
  };
  Serial.printf("[RELAY-TEST] Pulsing valves safely then paired pump test (polarity=%s)...\n",
                activeLow_ ? "ACTIVE-LOW" : "ACTIVE-HIGH");
  for (int i = 0; i < 3; ++i) {
    Serial.printf("  -> CH%d: %s ON (%s) for %lu ms\n",
                  i + 1, valveLabels[i], activeLow_ ? "LOW" : "HIGH",
                  static_cast<unsigned long>(holdMs));
    writeRelayPin(valvePins[i], true);
    delay(holdMs);
    writeRelayPin(valvePins[i], false);
    delay(300);
  }
  // SAFETY: Never dead-head pump against closed valves — open Tomato valve 150ms before pump,
  // stop pump 250ms before closing valve.
  Serial.printf("  -> CH4: IN4 Water Pump (GPIO23) + IN1 Tomato Valve paired ON for %lu ms\n",
                static_cast<unsigned long>(holdMs));
  writeRelayPin(Pins::RELAY_TOMATO_IN1, true);
  delay(Config::VALVE_OPEN_SETTLE_MS);
  writeRelayPin(Pins::RELAY_PUMP_IN4, true);
  delay(holdMs);
  writeRelayPin(Pins::RELAY_PUMP_IN4, false);
  delay(Config::PUMP_STOP_SETTLE_MS);
  writeRelayPin(Pins::RELAY_TOMATO_IN1, false);

  emergencyAllOff();
  physicalLoadsEnabled_ = prevLoadsEnabled;
  Serial.println(F("[RELAY-TEST] Done — all 4 channels OFF (previous loadsEnabled restored)."));
}

void RelayController::runZonePairTest(CropZoneId zone, uint32_t holdMs) {
  const bool prevLoadsEnabled = physicalLoadsEnabled_;
  emergencyAllOff();
  if (zone == CropZoneId::NONE) {
    Serial.println(F("[RELAY-TEST] Usage: testzone <tomato|chili|eggplant>"));
    return;
  }
  physicalLoadsEnabled_ = true;
  const int vPin = valvePinForZone(zone);
  Serial.printf("[RELAY-TEST] Opening %s Valve (GPIO%d) + Pump (GPIO%d) TOGETHER for %lu ms...\n",
                cropZoneDisplayName(zone), vPin, Pins::RELAY_PUMP_IN4,
                static_cast<unsigned long>(holdMs));
  writeRelayPin(vPin, true);
  delay(Config::VALVE_OPEN_SETTLE_MS);
  writeRelayPin(Pins::RELAY_PUMP_IN4, true);
  delay(holdMs);
  writeRelayPin(Pins::RELAY_PUMP_IN4, false);
  delay(Config::PUMP_STOP_SETTLE_MS);
  writeRelayPin(vPin, false);
  emergencyAllOff();
  physicalLoadsEnabled_ = prevLoadsEnabled;
  Serial.println(F("[RELAY-TEST] Pair test complete — Valve & Pump OFF (previous loadsEnabled restored)."));
}

bool RelayController::verifyHardwareConsistency() {
  uint8_t openCount = 0;
  for (uint8_t i = 0; i < 3; ++i) {
    if (valveOn_[i]) ++openCount;
  }

  // Violation: more than 1 valve open, or pump on with 0 valves open
  if (openCount > 1 || (pumpCommandedOn_ && openCount != 1)) {
    emergencyAllOff("verifyHardwareConsistency");
    return false;
  }

  // Re-assert desired pin levels in case of EMI glitch
  for (uint8_t i = 0; i < 3; ++i) {
    writeRelayPin(valvePinForZone(static_cast<CropZoneId>(i)),
                  valveOn_[i] && physicalLoadsEnabled_);
  }
  writeRelayPin(Pins::RELAY_PUMP_IN4, pumpCommandedOn_ && physicalLoadsEnabled_);
  return true;
}

bool RelayController::isValveOn(CropZoneId zone) const {
  const uint8_t idx = static_cast<uint8_t>(zone);
  return (idx < 3) ? valveOn_[idx] && !valvesCutoff_.load() : false;
}

void RelayController::writeRelayPin(int pin, bool energize) {
  if (pin < 0) return;
  // Serialize deadline GPIO writes with the safety loop's periodic reassertion.
  // Once cut off, no stale desired state can energize a relay again.
  portENTER_CRITICAL(&deadlineMux_);
  if (pumpCutoff_.load() && pin == Pins::RELAY_PUMP_IN4) energize = false;
  if (valvesCutoff_.load()) energize = false;
  const int activeLevel   = activeLow_ ? LOW : HIGH;
  const int inactiveLevel = activeLow_ ? HIGH : LOW;
  digitalWrite(pin, energize ? activeLevel : inactiveLevel);
  portEXIT_CRITICAL(&deadlineMux_);
}

void RelayController::cancelDeadline() {
  portENTER_CRITICAL(&deadlineMux_);
  pumpDeadlineUs_ = 0;
  valveDeadlineUs_ = 0;
  portEXIT_CRITICAL(&deadlineMux_);
  if (deadlineTimer_) esp_timer_stop(deadlineTimer_);
}

bool RelayController::startTimedPump(uint32_t durationMs, const char* callerTag) {
  if (!deadlineTimer_ || durationMs == 0) return false;
  cancelDeadline();
  return physicalLoadsEnabled_ && setPump(true, callerTag, durationMs);
}

void RelayController::deadlineCallback(void* context) {
  auto* self = static_cast<RelayController*>(context);
  uint64_t nextDelayUs = 0;
  portENTER_CRITICAL(&self->deadlineMux_);
  const int64_t now = esp_timer_get_time();
  const int off = self->activeLow_ ? HIGH : LOW;
  if (self->pumpDeadlineUs_ > 0) {
    if (now >= self->pumpDeadlineUs_) {
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_PUMP_IN4), off);
      self->pumpCutoff_ = true;
      self->timedPumpStoppedAtMs_ = millis();
      self->pumpDeadlineUs_ = 0;
      self->valveDeadlineUs_ = now + uint64_t(Config::PUMP_STOP_SETTLE_MS) * 1000ULL;
      nextDelayUs = uint64_t(Config::PUMP_STOP_SETTLE_MS) * 1000ULL;
    } else {
      nextDelayUs = self->pumpDeadlineUs_ - now;
    }
  } else if (self->valveDeadlineUs_ > 0) {
    if (now >= self->valveDeadlineUs_) {
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_TOMATO_IN1), off);
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_CHILI_IN2), off);
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_EGGPLANT_IN3), off);
      self->valvesCutoff_ = true;
      self->valveDeadlineUs_ = 0;
    } else {
      nextDelayUs = self->valveDeadlineUs_ - now;
    }
  }
  portEXIT_CRITICAL(&self->deadlineMux_);
  // The ESP timer task performs only bounded GPIO work: no I/O, allocation, or controller mutation.
  if (nextDelayUs && esp_timer_start_once(self->deadlineTimer_, nextDelayUs) != ESP_OK) {
    portENTER_CRITICAL(&self->deadlineMux_);
    if (self->pumpDeadlineUs_ == 0 && self->valveDeadlineUs_ > 0) {
      // If pressure-relief scheduling fails, leave no valve energized indefinitely.
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_TOMATO_IN1), off);
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_CHILI_IN2), off);
      gpio_set_level(static_cast<gpio_num_t>(Pins::RELAY_EGGPLANT_IN3), off);
      self->valvesCutoff_ = true;
      self->valveDeadlineUs_ = 0;
    }
    portEXIT_CRITICAL(&self->deadlineMux_);
  }
}

int RelayController::valvePinForZone(CropZoneId zone) const {
  switch (zone) {
    case CropZoneId::TOMATO:   return Pins::RELAY_TOMATO_IN1;
    case CropZoneId::CHILI:    return Pins::RELAY_CHILI_IN2;
    case CropZoneId::EGGPLANT: return Pins::RELAY_EGGPLANT_IN3;
    default:                   return -1;
  }
}
