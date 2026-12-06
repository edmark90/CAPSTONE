/**
 * @file DiagnosticsManager.cpp
 * @brief Implementation of runtime health diagnostics, ESP32 reset-reason decoding,
 *        and interactive Serial bench CLI (including reservoir/rain/reminder simulation).
 */

#include "DiagnosticsManager.h"
#include <esp_system.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

namespace {
const char* decodeEspResetReason(esp_reset_reason_t reason) {
  switch (reason) {
    case ESP_RST_POWERON:   return "POWERON";
    case ESP_RST_EXT:       return "EXT_PIN";
    case ESP_RST_SW:        return "SW_RESTART";
    case ESP_RST_PANIC:     return "PANIC";
    case ESP_RST_INT_WDT:   return "INT_WDT";
    case ESP_RST_TASK_WDT:  return "TASK_WDT";
    case ESP_RST_WDT:       return "OTHER_WDT";
    case ESP_RST_DEEPSLEEP: return "DEEPSLEEP";
    case ESP_RST_BROWNOUT:  return "BROWNOUT";
    case ESP_RST_SDIO:      return "SDIO";
    default:                return "UNKNOWN";
  }
}
}  // namespace

void DiagnosticsManager::begin() {
  metrics_.freeHeapBytes     = ESP.getFreeHeap();
  metrics_.minFreeHeapBytes  = ESP.getMinFreeHeap();
  metrics_.lastSafetyCheckMs = millis();

  const esp_reset_reason_t reason = esp_reset_reason();
  metrics_.resetReasonCode = static_cast<int>(reason);
  snprintf(metrics_.resetReasonStr, sizeof(metrics_.resetReasonStr), "%s", decodeEspResetReason(reason));

  Serial.printf("[DIAG] Boot reset reason=%s (code=%d), FreeHeap=%lu B, MinFreeHeap=%lu B\n",
                metrics_.resetReasonStr,
                metrics_.resetReasonCode,
                static_cast<unsigned long>(metrics_.freeHeapBytes),
                static_cast<unsigned long>(metrics_.minFreeHeapBytes));
  if (reason == ESP_RST_BROWNOUT) {
    Serial.println(F("[DIAG] CRITICAL: Previous reset was BROWNOUT! Verify dedicated 5V supply, relay flyback protection, and common GND."));
  }
  Serial.println(F("[DIAG] Type 'help' in Serial Monitor (115200) for bench test commands."));
}

void DiagnosticsManager::recordSafetyLoopExecution(uint32_t nowMs) {
  if (metrics_.lastSafetyCheckMs != 0) {
    uint32_t delta = nowMs - metrics_.lastSafetyCheckMs;
    if (delta > metrics_.maxSafetyLoopDeltaMs) {
      metrics_.maxSafetyLoopDeltaMs = delta;
    }
  }
  metrics_.lastSafetyCheckMs = nowMs;
}

void DiagnosticsManager::updatePeriodicMetrics(uint32_t nowMs,
                                               const EventNotificationManager& events) {
  (void)nowMs;
  metrics_.freeHeapBytes     = ESP.getFreeHeap();
  metrics_.minFreeHeapBytes  = ESP.getMinFreeHeap();
  metrics_.droppedEventCount = events.droppedCount();
}

void DiagnosticsManager::printStatusReport(
    uint32_t nowMs,
    const RuntimeConfig& cfg,
    const ProvisioningPairingManager& provisioning,
    const EnvironmentReading& env,
    const SoilZoneStatus soil[3],
    const ReservoirReading& reservoir,
    const RainGateStatus& rain,
    const WeatherSnapshot& weather,
    const RelayController& relays,
    const IrrigationController& irrigation,
    const LcdManager& lcd) const {
  Serial.printf("================ SMART PLANT CARE %s STATUS ================\n",
                Config::FIRMWARE_VERSION);
  Serial.printf("Uptime: %lu s | Device: %s | BootId: %s | State: %s (Epoch %lu)\n",
                static_cast<unsigned long>(nowMs / 1000UL),
                provisioning.deviceId(),
                provisioning.bootId(),
                ProvisioningPairingManager::ownershipStateToString(provisioning.ownershipState()),
                static_cast<unsigned long>(provisioning.ownershipEpoch()));
  Serial.printf("ResetReason: %s (%d) | BootInterruptedWatering: %s | SetupAP: %s | SavedWiFi: %s\n",
                metrics_.resetReasonStr,
                metrics_.resetReasonCode,
                metrics_.bootInterruptedWatering ? "YES" : "NO",
                provisioning.isSetupApActive() ? "ACTIVE" : "INACTIVE",
                provisioning.hasWifiCredentials() ? provisioning.wifiSsid() : "<none>");
  Serial.printf("Mode: %s | Auto: %s | LoadsEnabled: %s | LCD(0x%02X): %s | Heap: %lu B (min %lu B) | MaxSafetyDelta: %lu ms\n",
                (cfg.mode == DeviceMode::OUTDOOR) ? "OUTDOOR" : "INDOOR",
                cfg.autoIrrigationEnabled ? "ON" : "OFF",
                relays.isPhysicalLoadsEnabled() ? "YES" : "NO (PAUSED)",
                lcd.detectedAddress(),
                lcd.isAvailable() ? "OK" : "NOT_FOUND",
                static_cast<unsigned long>(metrics_.freeHeapBytes),
                static_cast<unsigned long>(metrics_.minFreeHeapBytes),
                static_cast<unsigned long>(metrics_.maxSafetyLoopDeltaMs));
  Serial.printf("DHT22(GPIO4): valid=%s Temp=%.1fC(%s) Hum=%.1f%%(%s) | LDR(GPIO36): raw=%d RelLight=%.1f%%(%s)\n",
                env.dhtValid ? "Y" : "N",
                env.temperatureC,
                envBandShort(env.tempBand),
                env.humidityRh,
                envBandShort(env.humidityBand),
                env.ldrRaw,
                env.brightnessPct,
                envBandShort(env.lightBand));
  Serial.printf("Soil Tomato(34): raw=%d %.1f%% valid=%s dry=%s | Chili(35): raw=%d %.1f%% valid=%s dry=%s | Eggpl(33): raw=%d %.1f%% valid=%s dry=%s\n",
                soil[0].rawAdc, soil[0].moisturePct, soil[0].valid ? "Y" : "N", soil[0].needsWater ? "Y" : "N",
                soil[1].rawAdc, soil[1].moisturePct, soil[1].valid ? "Y" : "N", soil[1].needsWater ? "Y" : "N",
                soil[2].rawAdc, soil[2].moisturePct, soil[2].valid ? "Y" : "N", soil[2].needsWater ? "Y" : "N");
  Serial.printf("Reservoir(16/17): valid=%s everValid=%s AirGap=%.2f in Level=%.1f%% LevelState=%s SysState=%s waitRefill=%s ep=%lu streak=%u\n",
                reservoir.valid ? "Y" : "N",
                reservoir.everValid ? "Y" : "N",
                reservoir.airGapInches,
                reservoir.waterLevelPct,
                reservoirStateString(reservoir.state),
                reservoirSysStateString(reservoir.sysState),
                reservoir.waitingForRefill ? "Y" : "N",
                static_cast<unsigned long>(reservoir.emptyEpisodeId),
                static_cast<unsigned int>(reservoir.refillValidStreak));
  Serial.printf("Rain(32,wetLow=%s) & Weather: loc='%s' IntState=%s rawWet=%s wetConf=%s splash=%s (wetMs=%lu,dryMs=%lu,recRem=%lus) Forecast=%d%%(valid=%s,fresh=%s) Latch=%s\n",
                cfg.rainWetIsLow ? "Y" : "N",
                weather.locationName[0] != '\0' ? weather.locationName : "Detecting...",
                rainIntegrationStateString(rain.integrationState),
                rain.rawWet ? "WET" : "DRY",
                rain.wetConfirmed ? "YES" : "NO",
                rain.accidentalWet ? "YES" : "NO",
                static_cast<unsigned long>(rain.wetDurationMs),
                static_cast<unsigned long>(rain.dryDurationMs),
                static_cast<unsigned long>(rain.recoveryRemainingSec),
                weather.probabilityPct,
                weather.valid ? "Y" : "N",
                weather.fresh ? "Y" : "N",
                rain.rainSuspensionLatched ? "PAUSED" : "CLEAR");
  Serial.printf("Irrigation: State=%s Zone=%s(%s) Cmd=%s Valve=%s Pump=%s(%lus/%lus rem=%lus) EStop=%s Fault=%s LastAbort=%s\n",
                irrigationStateString(irrigation.state()),
                cropZoneDisplayName(irrigation.activeZone()),
                irrigation.isActiveRunManual() ? "MANUAL" : "AUTO",
                strlen(irrigation.activeCommandId()) > 0 ? irrigation.activeCommandId() : "-",
                cropZoneDisplayName(relays.activeValveZone()),
                relays.isPumpOn() ? "ON" : "OFF",
                static_cast<unsigned long>(irrigation.activePumpElapsedSec(nowMs)),
                static_cast<unsigned long>(irrigation.activeTargetDurationSec()),
                static_cast<unsigned long>(irrigation.activePumpRemainingSec(nowMs)),
                irrigation.isEmergencyStopped() ? "YES" : "NO",
                irrigation.isFaultLocked() ? "YES" : "NO",
                irrigation.lastAbortReason());
  Serial.println(F("======================================================================"));
}

void DiagnosticsManager::pollSerialCli(
    uint32_t nowMs,
    RuntimeConfig& ioConfig,
    ProvisioningPairingManager& provisioning,
    EnvironmentalSensors& envSensors,
    SoilMoistureManager& soil,
    ReservoirManager& reservoir,
    RainWeatherManager& rainWeather,
    RelayController& relays,
    IrrigationController& irrigation,
    BuzzerManager& buzzer,
    EventNotificationManager& events,
    LcdManager& lcd) {
  while (Serial.available() > 0) {
    char c = static_cast<char>(Serial.read());
    if (c == '\r') continue;
    if (c == '\n') {
      cliBuffer_[cliLen_] = '\0';
      if (cliLen_ > 0) {
        processCliLine(cliBuffer_,
                       nowMs,
                       ioConfig,
                       provisioning,
                       envSensors,
                       soil,
                       reservoir,
                       rainWeather,
                       relays,
                       irrigation,
                       buzzer,
                       events,
                       lcd);
      }
      cliLen_ = 0;
    } else if (cliLen_ + 1 < sizeof(cliBuffer_)) {
      cliBuffer_[cliLen_++] = c;
    }
  }
}

void DiagnosticsManager::processCliLine(
    char* line,
    uint32_t nowMs,
    RuntimeConfig& ioConfig,
    ProvisioningPairingManager& provisioning,
    EnvironmentalSensors& envSensors,
    SoilMoistureManager& soil,
    ReservoirManager& reservoir,
    RainWeatherManager& rainWeather,
    RelayController& relays,
    IrrigationController& irrigation,
    BuzzerManager& buzzer,
    EventNotificationManager& events,
    LcdManager& lcd) {
  char* cmd = strtok(line, " ");
  if (!cmd) return;

  if (strcmp(cmd, "help") == 0) {
    printCliHelp();
  } else if (strcmp(cmd, "status") == 0) {
    printStatusReport(nowMs,
                      ioConfig,
                      provisioning,
                      envSensors.reading(),
                      soil.allStatuses(),
                      reservoir.reading(),
                      rainWeather.rainStatus(),
                      rainWeather.weather(),
                      relays,
                      irrigation,
                      lcd);
  } else if (strcmp(cmd, "wifi") == 0) {
    char* ssid = strtok(nullptr, " ");
    char* pass = strtok(nullptr, "");
    if (ssid) {
      provisioning.saveWifiCredentials(ssid, pass ? pass : "");
    } else {
      Serial.println(F("Usage: wifi <ssid> <password>"));
    }
  } else if (strcmp(cmd, "testwifi") == 0) {
    char* ssid = strtok(nullptr, " ");
    char* pass = strtok(nullptr, "");
    provisioning.startSerialWifiTest(ssid, pass ? pass : "");
  } else if (strcmp(cmd, "wifiscan") == 0) {
    provisioning.printWifiScanToSerial();
  } else if (strcmp(cmd, "claimstate") == 0) {
    char* stStr    = strtok(nullptr, " ");
    char* epochStr = strtok(nullptr, " ");
    uint32_t ep    = epochStr ? static_cast<uint32_t>(strtoul(epochStr, nullptr, 10))
                              : (provisioning.ownershipEpoch() + 1);
    if (stStr) {
      provisioning.handleCloudMetaSnapshot(
          stStr, ep, strcmp(stStr, "RESET_PENDING") == 0, ioConfig, relays, irrigation, buzzer, events, lcd);
    } else {
      Serial.println(F("Usage: claimstate <UNCLAIMED|OWNED|RESET_PENDING> [epoch]"));
    }
  } else if (strcmp(cmd, "mode") == 0) {
    char* m = strtok(nullptr, " ");
    if (m && strcmp(m, "INDOOR") == 0) {
      ioConfig.mode = DeviceMode::INDOOR;
      Serial.println(F("[CLI] Mode set to INDOOR."));
    } else {
      ioConfig.mode = DeviceMode::OUTDOOR;
      Serial.println(F("[CLI] Mode set to OUTDOOR."));
    }
  } else if (strcmp(cmd, "simweather") == 0) {
    char* pStr = strtok(nullptr, " ");
    int prob   = pStr ? atoi(pStr) : -1;
    bool valid = (prob >= 0 && prob <= 100);
    rainWeather.updateWeatherSnapshot(valid, prob, nowMs, nowMs + 3600000UL, nowMs, "NEXT 3 H");
    rainWeather.evaluateRainGate(nowMs, ioConfig, buzzer, events);
    irrigation.serviceSafetyInterlocks(nowMs, ioConfig, provisioning.ownershipState());
    Serial.printf("[CLI] Injected simulated Open-Meteo weather: valid=%s prob=%d%%\n",
                  valid ? "YES" : "NO", prob);
  } else if (strcmp(cmd, "simtank") == 0) {
    char* arg = strtok(nullptr, " ");
    if (!arg || strcmp(arg, "off") == 0) {
      reservoir.injectSimulatedAirGapInches(NAN, false);
      Serial.println(F("[CLI] Reservoir simulation disabled (live HC-SR04 resumed)."));
    } else {
      float gapIn = strtof(arg, nullptr);
      reservoir.injectSimulatedAirGapInches(gapIn, true);
      const char* otherRestr =
          irrigation.nonReservoirRestrictionReason(ioConfig, provisioning.ownershipState());
      reservoir.sampleAndEvaluate(nowMs, ioConfig, buzzer, events, otherRestr);
      irrigation.serviceSafetyInterlocks(nowMs, ioConfig, provisioning.ownershipState());
      Serial.printf("[CLI] Injected simulated tank air-gap=%.2f in -> Level=%.1f%% SysState=%s\n",
                    gapIn,
                    reservoir.reading().waterLevelPct,
                    reservoirSysStateString(reservoir.reading().sysState));
    }
  } else if (strcmp(cmd, "simrain") == 0) {
    char* arg = strtok(nullptr, " ");
    if (!arg || strcmp(arg, "off") == 0) {
      rainWeather.injectSimulatedRainWet(false, false);
      Serial.println(F("[CLI] Rain sensor simulation disabled (live GPIO32 resumed)."));
    } else {
      const bool wet = (strcmp(arg, "wet") == 0 || strcmp(arg, "WET") == 0 || strcmp(arg, "1") == 0);
      rainWeather.injectSimulatedRainWet(wet, true);
      rainWeather.sampleRainSensor(nowMs, ioConfig);
      rainWeather.evaluateRainGate(nowMs, ioConfig, buzzer, events);
      irrigation.serviceSafetyInterlocks(nowMs, ioConfig, provisioning.ownershipState());
      Serial.printf("[CLI] Injected simulated rain DO=%s -> IntState=%s\n",
                    wet ? "WET" : "DRY",
                    rainIntegrationStateString(rainWeather.rainStatus().integrationState));
    }
  } else if (strcmp(cmd, "rainpolarity") == 0) {
    char* arg = strtok(nullptr, " ");
    bool wetIsLow = !rainWeather.isWetLow();
    if (arg && (strcmp(arg, "low") == 0 || strcmp(arg, "LOW") == 0)) {
      wetIsLow = true;
    } else if (arg && (strcmp(arg, "high") == 0 || strcmp(arg, "HIGH") == 0)) {
      wetIsLow = false;
    }
    ioConfig.rainWetIsLow = wetIsLow;
    rainWeather.setWetIsLow(wetIsLow);
    provisioning.saveHardwareCalibration(ioConfig);
    Serial.printf("[CLI] Rain sensor wet polarity set to active-%s (saved to NVS).\n",
                  wetIsLow ? "LOW" : "HIGH");
  } else if (strcmp(cmd, "remindertest") == 0) {
    char* firstStr  = strtok(nullptr, " ");
    char* repeatStr = strtok(nullptr, " ");
    if (!firstStr || strcmp(firstStr, "reset") == 0) {
      ioConfig.reservoirFirstReminderMs  = Config::RESERVOIR_FIRST_REMINDER_MS;
      ioConfig.reservoirRepeatReminderMs = Config::RESERVOIR_REPEAT_REMINDER_MS;
      Serial.println(F("[CLI] Restored production reminder intervals (first=60m, repeat=180m)."));
    } else {
      uint32_t firstSec  = static_cast<uint32_t>(strtoul(firstStr, nullptr, 10));
      uint32_t repeatSec = repeatStr ? static_cast<uint32_t>(strtoul(repeatStr, nullptr, 10)) : (firstSec * 3UL);
      if (firstSec < 5UL) firstSec = 5UL;
      if (repeatSec < 5UL) repeatSec = 5UL;
      ioConfig.reservoirFirstReminderMs  = firstSec * 1000UL;
      ioConfig.reservoirRepeatReminderMs = repeatSec * 1000UL;
      Serial.printf("[CLI] Set bench reminder test intervals: first=%lu s, repeat=%lu s.\n",
                    static_cast<unsigned long>(firstSec),
                    static_cast<unsigned long>(repeatSec));
    }
  } else if (strcmp(cmd, "enableloads") == 0) {
    ioConfig.physicalLoadsEnabled = true;
    relays.setPhysicalLoadsEnabled(true);
    Serial.println(F("[CLI] Physical relay loads ENABLED. Verify COM/NO wiring!"));
  } else if (strcmp(cmd, "disableloads") == 0) {
    ioConfig.physicalLoadsEnabled = false;
    relays.setPhysicalLoadsEnabled(false);
    Serial.println(F("[CLI] Physical relay loads DISABLED (safe bench mode)."));
  } else if (strcmp(cmd, "testrelay") == 0) {
    relays.runSequentialPinTest(1200);
  } else if (strcmp(cmd, "testzone") == 0) {
    char* cropStr = strtok(nullptr, " ");
    CropZoneId z = CropZoneId::NONE;
    if (cropStr && strcmp(cropStr, "tomato") == 0) z = CropZoneId::TOMATO;
    else if (cropStr && strcmp(cropStr, "chili") == 0) z = CropZoneId::CHILI;
    else if (cropStr && strcmp(cropStr, "eggplant") == 0) z = CropZoneId::EGGPLANT;
    relays.runZonePairTest(z, 3000);
  } else if (strcmp(cmd, "relaypolarity") == 0) {
    char* arg = strtok(nullptr, " ");
    bool nextActiveLow = !relays.isActiveLow();
    if (arg && (strcmp(arg, "low") == 0 || strcmp(arg, "LOW") == 0)) {
      nextActiveLow = true;
    } else if (arg && (strcmp(arg, "high") == 0 || strcmp(arg, "HIGH") == 0)) {
      nextActiveLow = false;
    }
    relays.setActiveLow(nextActiveLow);
  } else if (strcmp(cmd, "water") == 0) {
    char* cropStr = strtok(nullptr, " ");
    char* durStr  = strtok(nullptr, " ");
    CommandRequest req;
    req.valid = true;
    snprintf(req.commandId, sizeof(req.commandId), "cli-%lu", static_cast<unsigned long>(nowMs));
    req.type = CommandType::WATER_CROP;
    if (cropStr && strcmp(cropStr, "tomato") == 0) req.crop = CropZoneId::TOMATO;
    else if (cropStr && strcmp(cropStr, "chili") == 0) req.crop = CropZoneId::CHILI;
    else if (cropStr && strcmp(cropStr, "eggplant") == 0) req.crop = CropZoneId::EGGPLANT;
    else req.crop = CropZoneId::NONE;
    req.durationMs     = durStr ? static_cast<uint32_t>(strtoul(durStr, nullptr, 10))
                                : Config::DEFAULT_WATER_PULSE_MS;
    req.ownershipEpoch = provisioning.ownershipEpoch();
    const time_t nowSec = time(nullptr);
    const uint64_t wallEpochMs =
        (nowSec > 1700000000L) ? (static_cast<uint64_t>(nowSec) * 1000ULL + (nowMs % 1000ULL)) : 0ULL;
    if (wallEpochMs == 0ULL) {
      Serial.println(F("[CLI] Clock not yet synced; wait for Wi-Fi/NTP before running CLI water."));
    }
    req.protocolVersion = CommandProtocol::VERSION;
    snprintf(req.expectedBootId, sizeof(req.expectedBootId), "%s", provisioning.bootId());
    req.createdAtMs = wallEpochMs;
    req.expiresAtMs = (wallEpochMs > 0ULL) ? (wallEpochMs + CommandProtocol::TTL_MS) : 0ULL;
    irrigation.handleCommand(
        req, nowMs, wallEpochMs, provisioning.ownershipEpoch(), ioConfig, provisioning.ownershipState());
  } else if (strcmp(cmd, "stop") == 0) {
    CommandRequest req;
    req.valid          = true;
    snprintf(req.commandId, sizeof(req.commandId), "cli-stop-%lu", static_cast<unsigned long>(nowMs));
    req.type           = CommandType::STOP_WATERING;
    req.ownershipEpoch = provisioning.ownershipEpoch();
    const time_t nowSec = time(nullptr);
    const uint64_t wallEpochMs =
        (nowSec > 1700000000L) ? (static_cast<uint64_t>(nowSec) * 1000ULL + (nowMs % 1000ULL)) : 0ULL;
    if (wallEpochMs == 0ULL) {
      Serial.println(F("[CLI] Clock not yet synced; wait for Wi-Fi/NTP before running CLI water."));
    }
    req.protocolVersion = CommandProtocol::VERSION;
    snprintf(req.expectedBootId, sizeof(req.expectedBootId), "%s", provisioning.bootId());
    req.createdAtMs = wallEpochMs;
    req.expiresAtMs = (wallEpochMs > 0ULL) ? (wallEpochMs + CommandProtocol::TTL_MS) : 0ULL;
    irrigation.handleCommand(
        req, nowMs, wallEpochMs, provisioning.ownershipEpoch(), ioConfig, provisioning.ownershipState());
  } else if (strcmp(cmd, "estop") == 0) {
    irrigation.triggerEmergencyStop("CLI_EMERGENCY_STOP");
    Serial.println(F("[CLI] Emergency stop triggered!"));
  } else if (strcmp(cmd, "clearfault") == 0) {
    if (irrigation.clearEmergencyStop()) {
      Serial.println(F("[CLI] Emergency stop / fault lockout cleared (hardware relays verified OFF)."));
    } else {
      Serial.println(F("[CLI] FAILED to clear lockout: hardware relays did not verify OFF!"));
    }
  } else if (strcmp(cmd, "mute") == 0) {
    ioConfig.buzzerMuted = true;
    buzzer.setMuted(true);
    Serial.println(F("[CLI] Buzzer muted."));
  } else if (strcmp(cmd, "unmute") == 0) {
    ioConfig.buzzerMuted = false;
    buzzer.setMuted(false);
    Serial.println(F("[CLI] Buzzer unmuted."));
  } else if (strcmp(cmd, "testbuzzer") == 0) {
    char* mode = strtok(nullptr, " ");
    if (mode && strcmp(mode, "passive") == 0) {
      buzzer.configureDriverMode(true, true);
    } else if (mode && strcmp(mode, "active") == 0) {
      buzzer.configureDriverMode(false, true);
    } else if (mode && strcmp(mode, "activelow") == 0) {
      buzzer.configureDriverMode(false, false);
    }
    buzzer.playDiagnosticBeep();
    Serial.println(F("[CLI] Played 2 test beeps on GPIO18. Try 'testbuzzer passive' or 'testbuzzer activelow' if silent."));
  } else if (strcmp(cmd, "factoryreset") == 0) {
    provisioning.initiateResetPendingLifecycle(
        provisioning.ownershipEpoch() + 1, relays, irrigation, buzzer, events);
    provisioning.finalizeLocalUnclaimAndEnterSetup(ioConfig, true, &irrigation, &lcd);
  } else {
    Serial.printf("[CLI] Unknown command '%s'. Type 'help'.\n", cmd);
  }
}

void DiagnosticsManager::printCliHelp() const {
  Serial.println(F("─── Smart Plant Care V3.2 Bench CLI Commands ───────────────────────────"));
  Serial.println(F("  status                                  : Print full sensor & state report"));
  Serial.println(F("  wifi <ssid> <password>                  : Save Wi-Fi credentials to NVS"));
  Serial.println(F("  testwifi <ssid> <password>              : Run live Wi-Fi verification test"));
  Serial.println(F("  wifiscan                                : Scan 2.4 GHz Wi-Fi (ch/rssi/auth)"));
  Serial.println(F("  claimstate <UNCLAIMED|OWNED|RESET_PENDING> [epoch] : Set ownership state"));
  Serial.println(F("  mode <OUTDOOR|INDOOR>                   : Switch outdoor/indoor mode"));
  Serial.println(F("  simweather <0..100 | -1>                : Simulate Open-Meteo rain prob %"));
  Serial.println(F("  simrain <wet|dry|off>                   : Simulate GPIO32 rain DO state"));
  Serial.println(F("  rainpolarity <low|high>                 : Set rain wet polarity (saved NVS)"));
  Serial.println(F("  simtank <inches|off>                    : Simulate HC-SR04 air-gap (1..7 in)"));
  Serial.println(F("  remindertest <firstSec> [repeatSec|reset]: Fast bench empty-reminder timers"));
  Serial.println(F("  enableloads / disableloads              : Enable/disable physical relay coils"));
  Serial.println(F("  testrelay                               : Pulse IN1..IN4 (GPIO25/26/27/23) 1.2s each"));
  Serial.println(F("  testzone <tomato|chili|eggplant>        : Open selected Valve + Pump TOGETHER (3s)"));
  Serial.println(F("  relaypolarity [low|high]                : Toggle relay active-LOW vs active-HIGH"));
  Serial.println(F("  water <tomato|chili|eggplant> [ms]      : Test manual watering (1000..15000 ms)"));
  Serial.println(F("  stop                                    : Test immediate STOP_WATERING command"));
  Serial.println(F("  estop / clearfault                      : Trigger or clear emergency lockout"));
  Serial.println(F("  mute / unmute                           : Mute or unmute GPIO18 buzzer"));
  Serial.println(F("  testbuzzer [active|activelow|passive]   : Test GPIO18 buzzer hardware mode"));
  Serial.println(F("  factoryreset                            : Run local RESET_PENDING unclaim"));
  Serial.println(F("────────────────────────────────────────────────────────────────────────"));
}
