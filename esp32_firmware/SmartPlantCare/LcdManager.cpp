#include "LcdManager.h"
#include <math.h>
#include <stdio.h>
#include <string.h>

namespace {

const char* irrigationStateCompact(IrrigationState st) {
  switch (st) {
    case IrrigationState::BOOT_SAFE:              return "BOOT";
    case IrrigationState::SELF_TEST:              return "TEST";
    case IrrigationState::IDLE_MONITORING:        return "READY";
    case IrrigationState::QUEUED:                 return "QUEUED";
    case IrrigationState::OPENING_SELECTED_VALVE: return "VALVE ON";
    case IrrigationState::PUMP_WATERING:          return "WATERING";
    case IrrigationState::PUMP_STOPPING:          return "STOPPING";
    case IrrigationState::CLOSING_VALVE:          return "CLOSING";
    case IrrigationState::SOAK_SETTLE:            return "SOAKING";
    case IrrigationState::SUSPENDED_RAIN:         return "RAIN OFF";
    case IrrigationState::FAULT_LOCKOUT:          return "LOCKOUT";
    default:                                      return "UNKNOWN";
  }
}

const char* lightBandCompact(EnvBand b) {
  switch (b) {
    case EnvBand::NORMAL:   return "OK";
    case EnvBand::LOW_VAL:  return "LOW";
    case EnvBand::HIGH_VAL: return "HI";
    default:                return "ERR";
  }
}

const char* reservoirStateCompact(ReservoirLevelState st) {
  switch (st) {
    case ReservoirLevelState::NORMAL:       return "OK";
    case ReservoirLevelState::LOW_WATER:    return "LOW";
    case ReservoirLevelState::CRITICAL:     return "CRIT";
    case ReservoirLevelState::EMPTY:        return "EMPT";
    case ReservoirLevelState::SENSOR_FAULT: return "ERR";
    default:                                return "UNK";
  }
}

void formatSoilPctToken(char out[5], const SoilZoneStatus& zone) {
  if (!zone.valid || !isfinite(zone.moisturePct)) {
    snprintf(out, 5, "ERR");
    return;
  }
  int pct = static_cast<int>(lroundf(zone.moisturePct));
  if (pct < 0) pct = 0;
  if (pct > 100) pct = 100;
  snprintf(out, 5, "%d%%", pct);
}

}  // namespace

bool LcdManager::begin() {
  Wire.begin(Pins::LCD_SDA, Pins::LCD_SCL, Config::I2C_CLOCK_HZ);
  detectedI2cAddr_ = scanI2cBus();

  if (detectedI2cAddr_ == 0x00) {
    Serial.println("[LCD] WARNING: No I2C device responded on SDA=21 / SCL=22.");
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
  char addrLine[Config::LCD_COLS + 1];
  snprintf(addrLine, sizeof(addrLine), "READY  ADDR:0x%02X", detectedI2cAddr_);
  formatPaddedRow(bootScreen[0], "SMART PLANT CARE");
  formatPaddedRow(bootScreen[1], addrLine);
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
      // Prefer common PCF8574 / PCF8574A LCD addresses (0x20-0x27, 0x38-0x3F)
      if (foundAddr == 0x00 ||
          (addr >= 0x20 && addr <= 0x27) ||
          (addr >= 0x38 && addr <= 0x3F)) {
        foundAddr = addr;
      }
    }
  }
  return foundAddr;
}

void LcdManager::triggerTemporaryOverlay(const char* line0,
                                         const char* line1,
                                         uint32_t durationMs) {
  formatPaddedRow(tempOverlayRows_[0], line0 ? line0 : "");
  formatPaddedRow(tempOverlayRows_[1], line1 ? line1 : "");
  tempOverlayActive_  = true;
  tempOverlayUntilMs_ = millis() + durationMs;
  // Immediately flush to LCD so transient Wi-Fi/Reset/Pairing events render with 0ms lag!
  if (lcdReady_) {
    renderLinesIfChanged(tempOverlayRows_);
  }
}

void LcdManager::triggerTemporaryOverlay(const char* line0,
                                         const char* line1,
                                         const char* line2,
                                         const char* line3,
                                         uint32_t durationMs) {
  // For legacy 4-line callers, prioritize the primary status lines on 16x2
  const char* row0 = (line0 && line0[0] != '\0') ? line0 : "";
  const char* row1 = (line1 && line1[0] != '\0') ? line1
                   : (line2 && line2[0] != '\0') ? line2
                   : (line3 && line3[0] != '\0') ? line3
                                                 : "";
  triggerTemporaryOverlay(row0, row1, durationMs);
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
  (void)deviceDisplayName;
  if (!lcdReady_) return;

  char nextLines[Config::LCD_ROWS][Config::LCD_COLS + 1];

  // 1. Hardware Emergency Stop while actively OWNED always takes highest priority
  if (ownershipState == OwnershipState::OWNED &&
      (irrigation.isEmergencyStopped() || irrigation.isFaultLocked())) {
    formatPaddedRow(nextLines[0], "!EMERGENCY STOP!");
    formatPaddedRow(nextLines[1], "ALL PUMPS: OFF");
    renderLinesIfChanged(nextLines);
    return;
  }

  // 2. Temporary event overlays (OWNER REMOVED, WIFI VERIFIED!, WRONG PASSWORD!, DEVICE PAIRED!)
  //    MUST show immediately and NEVER be blocked by disconnected tank/soil sensors!
  if (tempOverlayActive_) {
    if (int32_t(tempOverlayUntilMs_ - nowMs) > 0) {
      renderLinesIfChanged(tempOverlayRows_);
      return;
    }
    tempOverlayActive_ = false;
  }

  // 3. Dedicated Setup / Wi-Fi Verification / Pairing / Owner-Removal Screens
  //    NEVER hijacked by tank/soil sensor errors while box is unpaired or transitioning!
  if (ownershipState == OwnershipState::RESET_PENDING) {
    buildPageResetPending(nextLines);
    renderLinesIfChanged(nextLines);
    return;
  }

  if (wifiTesting) {
    buildPageWifiTesting(nextLines, pendingWifiSsid);
    renderLinesIfChanged(nextLines);
    return;
  }

  if (ownershipState == OwnershipState::CLAIM_PENDING) {
    buildPageClaimPending(nextLines, wifiConnected);
    renderLinesIfChanged(nextLines);
    return;
  }

  if (ownershipState != OwnershipState::OWNED) {
    buildPageSetupMode(nextLines, nowMs, deviceId);
    renderLinesIfChanged(nextLines);
    return;
  }

  // 4. Actively watering (OWNED): dedicated countdown screen stays visible
  if (irrigation.state() == IrrigationState::OPENING_SELECTED_VALVE ||
      irrigation.state() == IrrigationState::PUMP_WATERING ||
      irrigation.state() == IrrigationState::PUMP_STOPPING) {
    buildPageActiveWatering(nextLines, nowMs, irrigation);
    renderLinesIfChanged(nextLines);
    return;
  }

  // 5. Critical safety overlays (OWNED) — alternate cleanly so user can still read sensors!
  if (buildCriticalOverlay(nextLines, nowMs, cfg, env, soil, reservoir,
                           rain, weather, irrigation)) {
    renderLinesIfChanged(nextLines);
    return;
  }

  // 6. Normal rotation of only essential pages for 16x2 (OWNED)
  enum class PageId : uint8_t {
    OVERVIEW,
    SOIL,
    ENVIRONMENT,
    RESERVOIR,
    WEATHER_RAIN,
    OFFLINE_MODE
  };

  PageId pages[6];
  uint8_t totalPages = 0;

  pages[totalPages++] = PageId::OVERVIEW;
  pages[totalPages++] = PageId::SOIL;
  pages[totalPages++] = PageId::ENVIRONMENT;
  pages[totalPages++] = PageId::RESERVOIR;

  if (cfg.mode == DeviceMode::OUTDOOR) {
    pages[totalPages++] = PageId::WEATHER_RAIN;
  }

  if (!wifiConnected || !firebaseSynced) {
    pages[totalPages++] = PageId::OFFLINE_MODE;
  }

  if (currentPage_ >= totalPages) {
    currentPage_ = 0;
  }

  if (uint32_t(nowMs - lastPageSwitchAtMs_) >= Config::INTERVAL_LCD_PAGE_MS) {
    lastPageSwitchAtMs_ = nowMs;
    currentPage_        = (currentPage_ + 1) % totalPages;
  }

  switch (pages[currentPage_]) {
    case PageId::OVERVIEW:
      buildPageOverview(nextLines, cfg, wifiConnected, firebaseSynced, irrigation);
      break;
    case PageId::SOIL:
      buildPageSoil(nextLines, soil);
      break;
    case PageId::ENVIRONMENT:
      buildPageEnvironment(nextLines, env);
      break;
    case PageId::RESERVOIR:
      buildPageReservoir(nextLines, reservoir);
      break;
    case PageId::WEATHER_RAIN:
      buildPageWeatherRain(nextLines, cfg, rain, weather);
      break;
    case PageId::OFFLINE_MODE:
      buildPageOffline(nextLines, nowMs, lastSyncUptimeMs, irrigation);
      break;
  }

  renderLinesIfChanged(nextLines);
}

bool LcdManager::buildCriticalOverlay(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                      uint32_t nowMs,
                                      const RuntimeConfig& cfg,
                                      const EnvironmentReading& env,
                                      const SoilZoneStatus soil[3],
                                      const ReservoirReading& reservoir,
                                      const RainGateStatus& rain,
                                      const WeatherSnapshot& weather,
                                      const IrrigationController& irrigation) {
  (void)cfg;
  (void)env;
  (void)soil;
  (void)weather;
  (void)irrigation;

  const uint32_t slot = nowMs / Config::INTERVAL_LCD_PAGE_MS;

  // Priority 1: Reservoir Empty / Critical (alternates every 2nd slice so sensor pages remain viewable)
  if (reservoir.valid &&
      (reservoir.state == ReservoirLevelState::EMPTY ||
       reservoir.state == ReservoirLevelState::CRITICAL) &&
      (slot % 2 == 0)) {
    formatPaddedRow(lines[0],
                    reservoir.state == ReservoirLevelState::EMPTY
                        ? "! WATER EMPTY !"
                        : "!WATER CRITICAL!");
    formatPaddedRow(lines[1], "REFILL RESERVOIR");
    return true;
  }

  // Priority 2: Reservoir Sensor Disconnected / Fault (alternates every 3rd slice so other sensors stay visible)
  if ((!reservoir.valid || reservoir.state == ReservoirLevelState::SENSOR_FAULT) &&
      (slot % 3 == 0)) {
    formatPaddedRow(lines[0], "! TANK SENSOR !");
    formatPaddedRow(lines[1], "CHECK SENSOR");
    return true;
  }

  // Priority 3: Confirmed Rain Suspension (alternates every 3rd slice)
  if (rain.rainSuspensionLatched && (slot % 3 == 1)) {
    formatPaddedRow(lines[0], "!RAIN CONFIRMED!");
    formatPaddedRow(lines[1], "AUTO PUMP PAUSED");
    return true;
  }

  return false;
}

void LcdManager::buildPageOverview(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                   const RuntimeConfig& cfg,
                                   bool wifiConnected,
                                   bool firebaseSynced,
                                   const IrrigationController& irrigation) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  const char* modeStr = (cfg.mode == DeviceMode::OUTDOOR) ? "OUTDOOR" : "INDOOR";
  const char* netStr  = (wifiConnected && firebaseSynced) ? "ONLINE"
                      : wifiConnected                     ? "WIFI"
                                                          : "OFFLINE";

  snprintf(l0, sizeof(l0), "%-8s %7s", modeStr, netStr);
  snprintf(l1, sizeof(l1), "IRRIG: %-9s", irrigationStateCompact(irrigation.state()));

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageSoil(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                               const SoilZoneStatus soil[3]) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  char tom[5], chl[5], egg[5];
  formatSoilPctToken(tom, soil[0]);
  formatSoilPctToken(chl, soil[1]);
  formatSoilPctToken(egg, soil[2]);

  const bool tomFull = (strlen(tom) == 4);
  const bool chlFull = (strlen(chl) == 4);
  const bool eggFull = (strlen(egg) == 4);

  if (tomFull && chlFull) {
    snprintf(l0, sizeof(l0), "TOM:100 CHL:100%%");
  } else if (tomFull || chlFull) {
    snprintf(l0, sizeof(l0), "TOM:%s CHL:%s", tom, chl);
  } else {
    snprintf(l0, sizeof(l0), "TOM:%-3s  CHL:%-3s", tom, chl);
  }

  const bool anyErr = !soil[0].valid || !soil[1].valid || !soil[2].valid;
  const bool anyDry = (soil[0].valid && soil[0].needsWater) ||
                      (soil[1].valid && soil[1].needsWater) ||
                      (soil[2].valid && soil[2].needsWater);

  if (eggFull) {
    const char* statusTag = anyErr ? "S:ERR" : (anyDry ? "S:DRY" : "SOIL:OK");
    snprintf(l1, sizeof(l1), "EGG:%s %s", egg, statusTag);
  } else {
    const char* statusTag = anyErr ? "SOIL:ERR" : (anyDry ? "SOIL:DRY" : "SOIL:OK");
    snprintf(l1, sizeof(l1), "EGG:%-3s %s", egg, statusTag);
  }

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageEnvironment(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                      const EnvironmentReading& env) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  if (env.dhtValid && isfinite(env.temperatureC) && isfinite(env.humidityRh)) {
    int humInt = static_cast<int>(lroundf(env.humidityRh));
    if (humInt < 0) humInt = 0;
    if (humInt > 100) humInt = 100;

    if (humInt >= 100) {
      snprintf(l0, sizeof(l0), "T:%.1fC H:%d%%RH", env.temperatureC, humInt);
    } else {
      snprintf(l0, sizeof(l0), "T:%.1fC  H:%2d%%RH", env.temperatureC, humInt);
    }
  } else {
    snprintf(l0, sizeof(l0), "T:--.-C  H:--%%RH");
  }

  if (env.lightValid && isfinite(env.brightnessPct)) {
    int lightInt = static_cast<int>(lroundf(env.brightnessPct));
    if (lightInt < 0) lightInt = 0;
    if (lightInt > 100) lightInt = 100;
    snprintf(l1, sizeof(l1), "LIGHT:%3d%% (%s)", lightInt, lightBandCompact(env.lightBand));
  } else {
    snprintf(l1, sizeof(l1), "LIGHT: --%% (ERR)");
  }

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageReservoir(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                    const ReservoirReading& reservoir) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  if (reservoir.valid && isfinite(reservoir.waterLevelPct) &&
      isfinite(reservoir.airGapInches)) {
    int levelInt = static_cast<int>(lroundf(reservoir.waterLevelPct));
    if (levelInt < 0) levelInt = 0;
    if (levelInt > 100) levelInt = 100;
    snprintf(l0, sizeof(l0), "TANK:%3d%% (%s)",
             levelInt, reservoirStateCompact(reservoir.state));
    snprintf(l1, sizeof(l1), "AIR GAP: %.1f IN", reservoir.airGapInches);
  } else {
    snprintf(l0, sizeof(l0), "TANK: --%% (ERR)");
    snprintf(l1, sizeof(l1), "AIR GAP: UNKNOWN");
  }

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageWeatherRain(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                      const RuntimeConfig& cfg,
                                      const RainGateStatus& rain,
                                      const WeatherSnapshot& weather) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  const char* rainStr = (rain.rawWet && rain.accidentalWet)                    ? "ACC"
                      : (rain.sensorState == RainSensorState::WET_CONFIRMED)   ? "WET"
                      : (rain.sensorState == RainSensorState::WET_UNCONFIRMED) ? "CHK"
                      : (rain.sensorState == RainSensorState::DRY)             ? "DRY"
                                                                               : "ERR";
  snprintf(l0, sizeof(l0), "RAIN SENSOR: %s", rainStr);

  if (cfg.mode == DeviceMode::INDOOR) {
    snprintf(l1, sizeof(l1), "AUTO: INDOOR");
  } else if (rain.rainSuspensionLatched) {
    snprintf(l1, sizeof(l1), "AUTO: PAUSED");
  } else if (weather.valid && weather.fresh && weather.probabilityPct >= 0) {
    snprintf(l1, sizeof(l1), "RAIN PROB: %3d%%", weather.probabilityPct);
  } else if (rain.weatherUnavailableFault) {
    snprintf(l1, sizeof(l1), "RAIN PROB: --%%");
  } else {
    snprintf(l1, sizeof(l1), "AUTO: ALLOWED");
  }

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageActiveWatering(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                         uint32_t nowMs,
                                         const IrrigationController& irrigation) const {
  char l0[Config::LCD_COLS + 1];
  char l1[Config::LCD_COLS + 1];

  const CropZoneId zone = irrigation.activeZone();
  const int valveNum = (zone == CropZoneId::TOMATO)   ? 1
                     : (zone == CropZoneId::CHILI)    ? 2
                     : (zone == CropZoneId::EGGPLANT) ? 3
                                                      : 0;
  const uint32_t elapsedSec = irrigation.activePumpElapsedSec(nowMs);
  const uint32_t targetSec  = irrigation.activeTargetDurationSec();

  snprintf(l0, sizeof(l0), "WATER: %-9s", cropZoneDisplayName(zone));
  snprintf(l1, sizeof(l1), "%02lu:%02lu / %02lu:%02lu V%d",
           static_cast<unsigned long>(elapsedSec / 60),
           static_cast<unsigned long>(elapsedSec % 60),
           static_cast<unsigned long>(targetSec / 60),
           static_cast<unsigned long>(targetSec % 60),
           valveNum);

  formatPaddedRow(lines[0], l0);
  formatPaddedRow(lines[1], l1);
}

void LcdManager::buildPageSetupMode(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                    uint32_t nowMs,
                                    const char* deviceId) const {
  const bool showIdentityPage = ((nowMs / Config::INTERVAL_LCD_PAGE_MS) % 2 == 1);
  if (!showIdentityPage) {
    formatPaddedRow(lines[0], "SETUP MODE");
    formatPaddedRow(lines[1], "OPEN APP TO PAIR");
  } else {
    char l0[Config::LCD_COLS + 1];
    char l1[Config::LCD_COLS + 1];
    const char* idStr = (deviceId && deviceId[0] != '\0') ? deviceId : Secrets::DEFAULT_DEVICE_ID;
    snprintf(l0, sizeof(l0), "ID:%s", idStr);
    snprintf(l1, sizeof(l1), "PIN:%s", Secrets::DEFAULT_PROV_POP);
    formatPaddedRow(lines[0], l0);
    formatPaddedRow(lines[1], l1);
  }
}

void LcdManager::buildPageWifiTesting(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                      const char* pendingWifiSsid) const {
  formatPaddedRow(lines[0], "CONNECTING WIFI");
  formatPaddedRow(lines[1], (pendingWifiSsid && pendingWifiSsid[0] != '\0')
                                ? pendingWifiSsid
                                : "PLEASE WAIT...");
}

void LcdManager::buildPageClaimPending(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                       bool wifiConnected) const {
  formatPaddedRow(lines[0], "PAIRING DEVICE..");
  formatPaddedRow(lines[1], wifiConnected ? "FINISH IN APP" : "JOINING WI-FI...");
}

void LcdManager::buildPageResetPending(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const {
  formatPaddedRow(lines[0], "REMOVING OWNER..");
  formatPaddedRow(lines[1], "PLEASE WAIT");
}

void LcdManager::buildPageOffline(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                  uint32_t nowMs,
                                  uint32_t lastSyncUptimeMs,
                                  const IrrigationController& irrigation) const {
  (void)nowMs;
  (void)lastSyncUptimeMs;
  char l1[Config::LCD_COLS + 1];
  snprintf(l1, sizeof(l1), "SAFE: %-10s", irrigationStateCompact(irrigation.state()));

  formatPaddedRow(lines[0], "NETWORK OFFLINE");
  formatPaddedRow(lines[1], l1);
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
