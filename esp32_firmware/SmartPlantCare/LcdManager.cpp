#include "LcdManager.h"
#include <math.h>
#include <stdio.h>
#include <string.h>

namespace {

void formatSoilPctShort(char out[5], const SoilZoneStatus& zone) {
  if (!zone.valid || !isfinite(zone.moisturePct)) {
    snprintf(out, 5, "--");
    return;
  }
  int pct = static_cast<int>(lroundf(zone.moisturePct));
  if (pct < 0) pct = 0;
  if (pct > 100) pct = 100;
  snprintf(out, 5, "%d%%", pct);
}

const char* systemReadyLabel(const RuntimeConfig& cfg,
                             const ReservoirReading& reservoir,
                             const RainGateStatus& rain,
                             const IrrigationController& irrigation,
                             uint32_t nowMs) {
  for (uint8_t i = 0; i < 3; ++i) {
    if (irrigation.zoneSoakRemainingMs(static_cast<CropZoneId>(i), nowMs) > 0) return "Soaking";
  }
  if (rain.integrationState == RainIntegrationState::RAIN_MONITORING) return "Rain Watch";
  if (rain.integrationState == RainIntegrationState::SPLASH_WARNING) return "Check Rain";
  if (reservoir.state == ReservoirLevelState::LOW_WATER) return "Low Water";
  return cfg.autoIrrigationEnabled ? "Auto Ready" : "Man Ready";
}

}  // namespace

bool LcdManager::begin() {
  Wire.begin(Pins::LCD_SDA, Pins::LCD_SCL, Config::I2C_CLOCK_HZ);
  detectedI2cAddr_ = scanI2cBus();

  if (detectedI2cAddr_ == 0x00) {
    Serial.println("[LCD] WARNING: No I2C LCD responded on SDA=21 / SCL=22.");
    lcdReady_ = false;
    return false;
  }

#if defined(USE_LIQUIDCRYSTAL_I2C_FALLBACK)
  lcd_ = LiquidCrystal_I2C(detectedI2cAddr_, Config::LCD_COLS, Config::LCD_ROWS);
  lcd_.init();
  lcd_.backlight();
  lcdReady_ = true;
#else
  const int status = lcd_.begin(Config::LCD_COLS, Config::LCD_ROWS);
  if (status != 0) {
    Serial.printf("[LCD] hd44780_I2Cexp begin(%u,%u) failed with status=%d (addr=0x%02X)\n",
                  Config::LCD_COLS, Config::LCD_ROWS, status, detectedI2cAddr_);
    lcdReady_ = false;
    return false;
  }
  lcd_.backlight();
  lcdReady_ = true;
#endif

  for (uint8_t r = 0; r < Config::LCD_ROWS; ++r) {
    memset(displayedRows_[r], 0, sizeof(displayedRows_[r]));
  }

  char bootScreen[Config::LCD_ROWS][Config::LCD_COLS + 1];
  clearAllRows(bootScreen);
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(bootScreen[0], "  SMART PLANT CARE");
    formatPaddedRow(bootScreen[1], "System Initializing");
    char addrLine[Config::LCD_COLS + 1];
    snprintf(addrLine, sizeof(addrLine), "LCD 20x4 I2C: 0x%02X", detectedI2cAddr_);
    formatPaddedRow(bootScreen[2], addrLine);
    formatPaddedRow(bootScreen[3], "All Relays Safe OFF");
  } else {
    formatPaddedRow(bootScreen[0], "SMART PLANT CARE");
    char addrLine[Config::LCD_COLS + 1];
    snprintf(addrLine, sizeof(addrLine), "Ready  I2C:0x%02X", detectedI2cAddr_);
    formatPaddedRow(bootScreen[1], addrLine);
  }
  renderLinesIfChanged(bootScreen);

  lastPageSwitchAtMs_ = millis();
  return true;
}

uint8_t LcdManager::scanI2cBus() {
  uint8_t foundAddr = 0x00;
  Serial.println("[I2C] Scanning bus on SDA=GPIO21, SCL=GPIO22...");
  for (uint8_t addr = 0x08; addr < 0x78; ++addr) {
    Wire.beginTransmission(addr);
    const uint8_t err = Wire.endTransmission();
    if (err == 0) {
      Serial.printf("[I2C] Found device at address 0x%02X\n", addr);
      if (foundAddr == 0x00 ||
          (addr >= 0x20 && addr <= 0x27) ||
          (addr >= 0x38 && addr <= 0x3F)) {
        foundAddr = addr;
      }
    }
  }
  return foundAddr;
}

void LcdManager::clearAllRows(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const {
  for (uint8_t r = 0; r < Config::LCD_ROWS; ++r) {
    formatPaddedRow(lines[r], "");
  }
}

void LcdManager::triggerTemporaryOverlay(const char* line0,
                                         const char* line1,
                                         uint32_t durationMs) {
  clearAllRows(tempOverlayRows_);
  formatPaddedRow(tempOverlayRows_[0], line0 ? line0 : "");
  if constexpr (Config::LCD_ROWS >= 2) {
    formatPaddedRow(tempOverlayRows_[1], line1 ? line1 : "");
  }
  tempOverlayActive_  = true;
  tempOverlayUntilMs_ = millis() + durationMs;
  if (lcdReady_) {
    renderLinesIfChanged(tempOverlayRows_);
  }
}

void LcdManager::triggerTemporaryOverlay(const char* line0,
                                         const char* line1,
                                         const char* line2,
                                         const char* line3,
                                         uint32_t durationMs) {
  clearAllRows(tempOverlayRows_);
  if constexpr (Config::LCD_ROWS >= 4) {
    formatPaddedRow(tempOverlayRows_[0], line0 ? line0 : "");
    formatPaddedRow(tempOverlayRows_[1], line1 ? line1 : "");
    formatPaddedRow(tempOverlayRows_[2], line2 ? line2 : "");
    formatPaddedRow(tempOverlayRows_[3], line3 ? line3 : "");
    tempOverlayActive_  = true;
    tempOverlayUntilMs_ = millis() + durationMs;
    if (lcdReady_) {
      renderLinesIfChanged(tempOverlayRows_);
    }
  } else {
    const char* row0 = (line0 && line0[0] != '\0') ? line0 : "";
    const char* row1 = (line1 && line1[0] != '\0') ? line1
                     : (line2 && line2[0] != '\0') ? line2
                     : (line3 && line3[0] != '\0') ? line3
                                                   : "";
    triggerTemporaryOverlay(row0, row1, durationMs);
  }
}

void LcdManager::update(uint32_t nowMs,
                        const RuntimeConfig& cfg,
                        OwnershipState ownershipState,
                        bool wifiConnected,
                        bool firebaseSynced,
                        uint32_t lastSyncUptimeMs,
                        const EnvironmentReading& env,
                        const SoilZoneStatus soil[3],
                        const ReservoirReading& reservoir,
                        const RainGateStatus& rain,
                        const WeatherSnapshot& weather,
                        const IrrigationController& irrigation,
                        const char* deviceDisplayName,
                        bool wifiTesting,
                        const char* pendingWifiSsid,
                        const char* deviceId) {
  (void)firebaseSynced;
  (void)lastSyncUptimeMs;
  (void)weather;
  (void)deviceDisplayName;
  if (!lcdReady_) return;

  char nextLines[Config::LCD_ROWS][Config::LCD_COLS + 1];
  clearAllRows(nextLines);

  // ─── Priority 1: Emergency Stop / Hardware Fault Lockout ───────────────────
  if (ownershipState == OwnershipState::OWNED &&
      (irrigation.isEmergencyStopped() || irrigation.isFaultLocked())) {
    buildEmergencyScreen(nextLines, irrigation);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 2: Temporary Setup / Pairing / Reset Overlays ────────────────
  if (tempOverlayActive_) {
    if (int32_t(tempOverlayUntilMs_ - nowMs) > 0) {
      renderLinesIfChanged(tempOverlayRows_);
      return;
    }
    tempOverlayActive_ = false;
  }

  // ─── Priority 3: Unclaimed / Provisioning / Pairing Lifecycle ──────────────
  if (ownershipState == OwnershipState::RESET_PENDING) {
    buildResetPendingScreen(nextLines);
    renderLinesIfChanged(nextLines);
    return;
  }
  if (wifiTesting) {
    buildWifiTestingScreen(nextLines, pendingWifiSsid);
    renderLinesIfChanged(nextLines);
    return;
  }
  if (ownershipState == OwnershipState::CLAIM_PENDING) {
    buildClaimPendingScreen(nextLines, wifiConnected);
    renderLinesIfChanged(nextLines);
    return;
  }
  if (ownershipState != OwnershipState::OWNED) {
    buildSetupScreen(nextLines, nowMs, deviceId);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 4: Active Irrigation (Auto Elapsed vs Manual Remaining) ──────
  const IrrigationState irrSt = irrigation.state();
  if (irrSt == IrrigationState::QUEUED ||
      irrSt == IrrigationState::OPENING_SELECTED_VALVE ||
      irrSt == IrrigationState::PUMP_WATERING ||
      irrSt == IrrigationState::PUMP_STOPPING) {
    buildActiveWateringScreen(nextLines, nowMs, irrigation);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 5: Reservoir Empty / Waiting for Refill (NEVER hidden!) ──────
  if (reservoir.sysState == ReservoirSystemState::EMPTY ||
      reservoir.sysState == ReservoirSystemState::WAITING_FOR_REFILL) {
    buildReservoirEmptyScreen(nextLines, nowMs, cfg);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 6: Reservoir Sensor Fault (Strictly Distinct from Empty!) ────
  if (reservoir.sysState == ReservoirSystemState::SENSOR_FAULT &&
      irrSt != IrrigationState::SELF_TEST &&
      irrSt != IrrigationState::BOOT_SAFE) {
    buildReservoirFaultScreen(nextLines);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 7: Confirmed Refill Celebration Banner (12s Hold) ────────────
  if (reservoir.sysState == ReservoirSystemState::REFILL_CONFIRMED) {
    const bool allClear = irrigation.areAllSafetyConditionsClear(nowMs, cfg, ownershipState);
    buildReservoirRefilledScreen(nextLines, allClear, rain, cfg);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 8: Rain Suspension & Live ESP32 Dry Recovery Countdown ───────
  if (rain.rainSuspensionLatched && cfg.mode == DeviceMode::OUTDOOR) {
    buildRainSuspendedScreen(nextLines, rain);
    renderLinesIfChanged(nextLines);
    return;
  }

  // ─── Priority 9: Calm Normal Monitoring & Offline Rotation ─────────────────
  const uint8_t totalPages = wifiConnected ? 2 : 3;
  if (currentPage_ >= totalPages) {
    currentPage_ = 0;
  }
  if (uint32_t(nowMs - lastPageSwitchAtMs_) >= Config::INTERVAL_LCD_PAGE_MS) {
    lastPageSwitchAtMs_ = nowMs;
    currentPage_        = (currentPage_ + 1) % totalPages;
  }

  if (currentPage_ == 0) {
    buildClimateOverviewScreen(nextLines, cfg, env, reservoir, rain, irrigation, nowMs);
  } else if (currentPage_ == 1) {
    buildSoilTankScreen(nextLines, soil, reservoir);
  } else {
    buildOfflineScreen(nextLines, cfg);
  }

  renderLinesIfChanged(nextLines);
}

void LcdManager::buildEmergencyScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                      const IrrigationController& irrigation) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "   EMERGENCY STOP");
    formatPaddedRow(lines[1], "All Outputs Disabled");
    formatPaddedRow(lines[2], irrigation.isFaultLocked() ? "Relay/Runtime Fault" : "Stopped by User");
    formatPaddedRow(lines[3], "Clear in Mobile App");
  } else {
    formatPaddedRow(lines[0], "EMERGENCY STOP!");
    formatPaddedRow(lines[1], "All Pumps: OFF");
  }
}

void LcdManager::buildSetupScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                  uint32_t nowMs,
                                  const char* deviceId) const {
  const char* idStr = (deviceId && deviceId[0] != '\0') ? deviceId : Secrets::DEFAULT_DEVICE_ID;
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    char l2[Config::LCD_COLS + 1];
    snprintf(l2, sizeof(l2), "ID: %s", idStr);
    formatPaddedRow(lines[0], "     SETUP MODE");
    formatPaddedRow(lines[1], "Open App to Pair Box");
    formatPaddedRow(lines[2], l2);
    formatPaddedRow(lines[3], "Hotspot Ready");
  } else {
    const bool showId = ((nowMs / Config::INTERVAL_LCD_PAGE_MS) % 2 == 1);
    if (!showId) {
      formatPaddedRow(lines[0], "SETUP MODE");
      formatPaddedRow(lines[1], "Open App to Pair");
    } else {
      char l1[Config::LCD_COLS + 1];
      snprintf(l1, sizeof(l1), "%s", idStr);
      formatPaddedRow(lines[0], "DEVICE ID:");
      formatPaddedRow(lines[1], l1);
    }
  }
}

void LcdManager::buildWifiTestingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                        const char* pendingWifiSsid) const {
  const char* ssid = (pendingWifiSsid && pendingWifiSsid[0] != '\0') ? pendingWifiSsid : "Please wait...";
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "  CONNECTING WI-FI");
    formatPaddedRow(lines[1], ssid);
    formatPaddedRow(lines[2], "Verifying Password..");
    formatPaddedRow(lines[3], "Please Wait");
  } else {
    formatPaddedRow(lines[0], "CONNECTING WIFI");
    formatPaddedRow(lines[1], ssid);
  }
}

void LcdManager::buildClaimPendingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                         bool wifiConnected) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "   PAIRING DEVICE");
    formatPaddedRow(lines[1], wifiConnected ? "WiFi: Connected" : "WiFi: Connecting...");
    formatPaddedRow(lines[2], "Completing Claim");
    formatPaddedRow(lines[3], "Finish in Mobile App");
  } else {
    formatPaddedRow(lines[0], "PAIRING DEVICE..");
    formatPaddedRow(lines[1], wifiConnected ? "Finish in App" : "Joining WiFi...");
  }
}

void LcdManager::buildResetPendingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "   RESETTING UNIT");
    formatPaddedRow(lines[1], "Removing Owner...");
    formatPaddedRow(lines[2], "All Outputs OFF");
    formatPaddedRow(lines[3], "Please Wait");
  } else {
    formatPaddedRow(lines[0], "REMOVING OWNER..");
    formatPaddedRow(lines[1], "Please Wait");
  }
}

void LcdManager::buildReservoirFaultScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], " TANK SENSOR FAULT");
    formatPaddedRow(lines[1], "Sensor Unavailable");
    formatPaddedRow(lines[2], "Irrigation Disabled");
    formatPaddedRow(lines[3], "Check Ultrasonic");
  } else {
    formatPaddedRow(lines[0], "TANK SENSOR ERR");
    formatPaddedRow(lines[1], "Check Ultrasonic");
  }
}

void LcdManager::buildActiveWateringScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                           uint32_t nowMs,
                                           const IrrigationController& irrigation) const {
  const bool isManual       = irrigation.isActiveRunManual();
  const char* plantName     = cropZoneTitleName(irrigation.activeZone());
  const uint32_t elapsedSec = irrigation.activePumpElapsedSec(nowMs);
  const uint32_t remainSec  = irrigation.activePumpRemainingSec(nowMs);
  const bool isStopping     = (irrigation.state() == IrrigationState::PUMP_STOPPING);
  const bool isOpeningValve = (irrigation.state() == IrrigationState::QUEUED ||
                               irrigation.state() == IrrigationState::OPENING_SELECTED_VALVE);

  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    char l1[Config::LCD_COLS + 1];
    char l3[Config::LCD_COLS + 1];
    snprintf(l1, sizeof(l1), "Plant: %s", plantName);
    if (isManual) {
      snprintf(l3, sizeof(l3), "Remaining: %02lu:%02lu",
               static_cast<unsigned long>(remainSec / 60UL),
               static_cast<unsigned long>(remainSec % 60UL));
      formatPaddedRow(lines[0], " MANUAL IRRIGATION");
    } else {
      snprintf(l3, sizeof(l3), "Elapsed: %02lu:%02lu",
               static_cast<unsigned long>(elapsedSec / 60UL),
               static_cast<unsigned long>(elapsedSec % 60UL));
      formatPaddedRow(lines[0], "  AUTO IRRIGATION");
    }
    formatPaddedRow(lines[1], l1);
    formatPaddedRow(lines[2], isStopping ? "Status: Stopping"
                                         : (isOpeningValve ? "Status: Open Valve" : "Status: Watering"));
    formatPaddedRow(lines[3], l3);
  } else {
    char l0[Config::LCD_COLS + 1];
    char l1[Config::LCD_COLS + 1];
    if (isManual) {
      snprintf(l0, sizeof(l0), "MAN: %s", plantName);
      snprintf(l1, sizeof(l1), "%s %02lu:%02lu",
               isStopping ? "Stopping " : (isOpeningValve ? "OpenVlv: " : "Remain:  "),
               static_cast<unsigned long>(remainSec / 60UL),
               static_cast<unsigned long>(remainSec % 60UL));
    } else {
      snprintf(l0, sizeof(l0), "AUTO: %s", plantName);
      snprintf(l1, sizeof(l1), "%s %02lu:%02lu",
               isStopping ? "Stopping " : (isOpeningValve ? "OpenVlv: " : "Elapsed: "),
               static_cast<unsigned long>(elapsedSec / 60UL),
               static_cast<unsigned long>(elapsedSec % 60UL));
    }
    formatPaddedRow(lines[0], l0);
    formatPaddedRow(lines[1], l1);
  }
}

void LcdManager::buildReservoirEmptyScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                           uint32_t nowMs,
                                           const RuntimeConfig& cfg) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "  RESERVOIR EMPTY");
    formatPaddedRow(lines[1], "Please Refill Tank");
    formatPaddedRow(lines[2], cfg.autoIrrigationEnabled ? "Auto: Waiting" : "Auto: Off");
    formatPaddedRow(lines[3], "Manual: Disabled");
  } else {
    // Keep "RESERVOIR EMPTY" pinned on Row 0 at all times; gently alternate Row 1 every 3.5s
    formatPaddedRow(lines[0], "RESERVOIR EMPTY");
    const bool showWaitDetail = ((nowMs / Config::INTERVAL_LCD_PAGE_MS) % 2 == 1);
    if (!showWaitDetail) {
      formatPaddedRow(lines[1], "Please Refill");
    } else {
      formatPaddedRow(lines[1], cfg.autoIrrigationEnabled ? "Auto:Wait Man:No" : "Manual: Disabled");
    }
  }
}

void LcdManager::buildReservoirRefilledScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                              bool allSafetyClear,
                                              const RainGateStatus& rain,
                                              const RuntimeConfig& cfg) const {
  const char* restrictedLine =
      (rain.rainSuspensionLatched && cfg.mode == DeviceMode::OUTDOOR) ? "Paused: Rain"
      : !cfg.physicalLoadsEnabled                                     ? "Output Paused"
                                                                      : "Check Safety";
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], " RESERVOIR REFILLED");
    formatPaddedRow(lines[1], "Water Available");
    formatPaddedRow(lines[2], "Checking Plants");
    formatPaddedRow(lines[3], allSafetyClear ? "System Ready" : restrictedLine);
  } else {
    formatPaddedRow(lines[0], "TANK REFILLED!");
    formatPaddedRow(lines[1], allSafetyClear ? "System Ready" : restrictedLine);
  }
}

void LcdManager::buildRainSuspendedScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                          const RainGateStatus& rain) const {
  const uint32_t remSec = rain.recoveryRemainingSec;
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    char l3[Config::LCD_COLS + 1];
    formatPaddedRow(lines[0], rain.offlineRainSuspended ? " RAIN PAUSE (LOCAL)" : "   RAIN DETECTED");
    formatPaddedRow(lines[1], "Irrigation Paused");
    if (rain.rawWet) {
      formatPaddedRow(lines[2], "Sensor: Wet");
      formatPaddedRow(lines[3], "Waiting for Dry...");
    } else {
      formatPaddedRow(lines[2], "Waiting for Dry");
      snprintf(l3, sizeof(l3), "Recovery: %02lu:%02lu",
               static_cast<unsigned long>(remSec / 60UL),
               static_cast<unsigned long>(remSec % 60UL));
      formatPaddedRow(lines[3], l3);
    }
  } else {
    formatPaddedRow(lines[0], rain.offlineRainSuspended ? "RAIN PAUSE LOCAL" : "RAIN DETECTED");
    if (rain.rawWet) {
      formatPaddedRow(lines[1], "Watering Paused");
    } else {
      char l1[Config::LCD_COLS + 1];
      snprintf(l1, sizeof(l1), "Dry Wait: %02lu:%02lu",
               static_cast<unsigned long>(remSec / 60UL),
               static_cast<unsigned long>(remSec % 60UL));
      formatPaddedRow(lines[1], l1);
    }
  }
}

void LcdManager::buildOfflineScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                    const RuntimeConfig& cfg) const {
  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    formatPaddedRow(lines[0], "    OFFLINE MODE");
    formatPaddedRow(lines[1], "WiFi: Disconnected");
    formatPaddedRow(lines[2], cfg.autoIrrigationEnabled ? "Auto Mode: Local" : "Mode: Manual");
    formatPaddedRow(lines[3], "Reconnecting...");
  } else {
    formatPaddedRow(lines[0], "OFFLINE MODE");
    formatPaddedRow(lines[1], cfg.autoIrrigationEnabled ? "Auto:Local WiFi-" : "Reconnecting...");
  }
}

void LcdManager::buildClimateOverviewScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                            const RuntimeConfig& cfg,
                                            const EnvironmentReading& env,
                                            const ReservoirReading& reservoir,
                                            const RainGateStatus& rain,
                                            const IrrigationController& irrigation,
                                            uint32_t nowMs) const {
  const char* sysLabel = systemReadyLabel(cfg, reservoir, rain, irrigation, nowMs);

  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    char l1[Config::LCD_COLS + 1];
    char l2[Config::LCD_COLS + 1];
    char l3[Config::LCD_COLS + 1];

    if (env.dhtValid && isfinite(env.temperatureC) && isfinite(env.humidityRh)) {
      int hum = constrain(static_cast<int>(lroundf(env.humidityRh)), 0, 100);
      snprintf(l1, sizeof(l1), "Temp:%.1fC  Hum:%d%%", env.temperatureC, hum);
    } else {
      snprintf(l1, sizeof(l1), "Temp:--.-C  Hum:--%%");
    }

    if (env.lightValid && isfinite(env.brightnessPct)) {
      int lgt = constrain(static_cast<int>(lroundf(env.brightnessPct)), 0, 100);
      snprintf(l2, sizeof(l2), "Light: %d%%", lgt);
    } else {
      snprintf(l2, sizeof(l2), "Light: --%%");
    }

    snprintf(l3, sizeof(l3), "System: %s", sysLabel);

    formatPaddedRow(lines[0], "  SMART PLANT CARE");
    formatPaddedRow(lines[1], l1);
    formatPaddedRow(lines[2], l2);
    formatPaddedRow(lines[3], l3);
  } else {
    char l0[Config::LCD_COLS + 1];
    char l1[Config::LCD_COLS + 1];

    if (env.dhtValid && isfinite(env.temperatureC) && isfinite(env.humidityRh)) {
      int hum = constrain(static_cast<int>(lroundf(env.humidityRh)), 0, 100);
      snprintf(l0, sizeof(l0), "T:%.1fC  H:%2d%%", env.temperatureC, hum);
    } else {
      snprintf(l0, sizeof(l0), "T:--.-C  H:--%%");
    }

    if (env.lightValid && isfinite(env.brightnessPct)) {
      int lgt = constrain(static_cast<int>(lroundf(env.brightnessPct)), 0, 100);
      snprintf(l1, sizeof(l1), "L:%3d%% %-9.9s", lgt, sysLabel);
    } else {
      snprintf(l1, sizeof(l1), "L: --%% %-9.9s", sysLabel);
    }

    formatPaddedRow(lines[0], l0);
    formatPaddedRow(lines[1], l1);
  }
}

void LcdManager::buildSoilTankScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                     const SoilZoneStatus soil[3],
                                     const ReservoirReading& reservoir) const {
  char tom[5], chl[5], egg[5];
  formatSoilPctShort(tom, soil[0]);
  formatSoilPctShort(chl, soil[1]);
  formatSoilPctShort(egg, soil[2]);

  int tankInt = (reservoir.valid && isfinite(reservoir.waterLevelPct))
                    ? constrain(static_cast<int>(lroundf(reservoir.waterLevelPct)), 0, 100)
                    : -1;

  if constexpr (Config::LCD_ROWS >= 4 && Config::LCD_COLS >= 20) {
    char l1[Config::LCD_COLS + 1];
    char l2[Config::LCD_COLS + 1];
    char l3[Config::LCD_COLS + 1];
    snprintf(l1, sizeof(l1), "Tom:%-4s Chl:%-4s", tom, chl);
    snprintf(l2, sizeof(l2), "Eggplant: %s", egg);
    if (tankInt >= 0) {
      snprintf(l3, sizeof(l3), "Water Tank: %d%%", tankInt);
    } else {
      snprintf(l3, sizeof(l3), "Water Tank: --%%");
    }
    formatPaddedRow(lines[0], "  SOIL & RESERVOIR");
    formatPaddedRow(lines[1], l1);
    formatPaddedRow(lines[2], l2);
    formatPaddedRow(lines[3], l3);
  } else {
    char l0[Config::LCD_COLS + 1];
    char l1[Config::LCD_COLS + 1];
    auto fmtNum = [](char out[4], const SoilZoneStatus& zs) {
      if (!zs.valid || !isfinite(zs.moisturePct)) {
        snprintf(out, 4, "--");
      } else {
        int pct = constrain(static_cast<int>(lroundf(zs.moisturePct)), 0, 100);
        snprintf(out, 4, "%d", pct);
      }
    };
    char tNum[4], cNum[4], eNum[4];
    fmtNum(tNum, soil[0]);
    fmtNum(cNum, soil[1]);
    fmtNum(eNum, soil[2]);
    // Fits all 3 values cleanly inside 16 chars even at 100% ("T100 C100 E100%")
    snprintf(l0, sizeof(l0), "T%s C%s E%s%%", tNum, cNum, eNum);
    if (tankInt >= 0) {
      snprintf(l1, sizeof(l1), "Tank:%3d%% %s",
               tankInt,
               reservoir.state == ReservoirLevelState::LOW_WATER ? "(Low)" : "(OK)");
    } else {
      snprintf(l1, sizeof(l1), "Tank: --%%");
    }
    formatPaddedRow(lines[0], l0);
    formatPaddedRow(lines[1], l1);
  }
}

void LcdManager::renderLinesIfChanged(const char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) {
  for (uint8_t row = 0; row < Config::LCD_ROWS; ++row) {
    if (strncmp(displayedRows_[row], lines[row], Config::LCD_COLS) != 0) {
      memcpy(displayedRows_[row], lines[row], Config::LCD_COLS + 1);
      lcd_.setCursor(0, row);
      lcd_.print(displayedRows_[row]);
    }
  }
}

void LcdManager::formatPaddedRow(char out[Config::LCD_COLS + 1], const char* text) const {
  size_t i = 0;
  if (text) {
    while (text[i] != '\0' && i < Config::LCD_COLS) {
      out[i] = text[i];
      ++i;
    }
  }
  while (i < Config::LCD_COLS) {
    out[i++] = ' ';
  }
  out[Config::LCD_COLS] = '\0';
}
