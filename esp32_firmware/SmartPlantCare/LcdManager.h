#pragma once
/**
 * @file LcdManager.h
 * @brief Clean, flicker-free I2C LCD controller (SDA=GPIO21, SCL=GPIO22) supporting BOTH
 *        16x2 (default physical unit) and 20x4 modules via valid C++17 `if constexpr`.
 *
 * PRIORITY ORDER (ordinary pages NEVER hide critical safety warnings):
 * 1. Emergency Stop / Hardware Fault Lockout
 * 2. Temporary Pairing / Wi-Fi Verification / Reset Overlays
 * 3. Unclaimed / Setup / Pairing States
 * 4. Reservoir Sensor Fault (distinct from Empty!)
 * 5. Active Irrigation (Auto Elapsed vs Manual Remaining)
 * 6. Reservoir Empty / Waiting for Refill
 * 7. Reservoir Refilled Confirmation (shows "System Ready" ONLY if all other safety gates pass!)
 * 8. Rain Suspension & Live ESP32 Dry Recovery Countdown
 * 9. Calm Normal Monitoring & Offline Mode
 */

#include <Arduino.h>
#include <Wire.h>
#include "Config.h"
#include "IrrigationController.h"
#include "Models.h"
#include "Pins.h"
#include "SecretsTemplate.h"

#if defined(USE_LIQUIDCRYSTAL_I2C_FALLBACK)
#include <LiquidCrystal_I2C.h>
#else
#include <hd44780.h>
#include <hd44780ioClass/hd44780_I2Cexp.h>
#endif

class LcdManager {
 public:
  bool begin();

  void update(uint32_t nowMs,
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
              const char* deviceDisplayName = "SMART PLANT CARE",
              bool wifiTesting = false,
              const char* pendingWifiSsid = nullptr,
              const char* deviceId = nullptr);

  void triggerTemporaryOverlay(const char* line0,
                               const char* line1,
                               uint32_t durationMs = 4500);

  void triggerTemporaryOverlay(const char* line0,
                               const char* line1,
                               const char* line2,
                               const char* line3,
                               uint32_t durationMs = 4500);

  uint8_t detectedAddress() const { return detectedI2cAddr_; }
  bool    isAvailable() const { return lcdReady_; }

 private:
  uint8_t scanI2cBus();
  void    renderLinesIfChanged(const char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]);
  void    formatPaddedRow(char out[Config::LCD_COLS + 1], const char* text) const;
  void    clearAllRows(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const;

  void buildEmergencyScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                            const IrrigationController& irrigation) const;
  void buildSetupScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                        uint32_t nowMs,
                        const char* deviceId) const;
  void buildWifiTestingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                              const char* pendingWifiSsid) const;
  void buildClaimPendingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                               bool wifiConnected) const;
  void buildResetPendingScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const;
  void buildReservoirFaultScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1]) const;
  void buildActiveWateringScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                 uint32_t nowMs,
                                 const IrrigationController& irrigation) const;
  void buildReservoirEmptyScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                 uint32_t nowMs,
                                 const RuntimeConfig& cfg) const;
  void buildReservoirRefilledScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                    bool allSafetyClear,
                                    const RainGateStatus& rain,
                                    const RuntimeConfig& cfg) const;
  void buildRainSuspendedScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                const RainGateStatus& rain) const;
  void buildOfflineScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                          const RuntimeConfig& cfg) const;
  void buildClimateOverviewScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                                  const RuntimeConfig& cfg,
                                  const EnvironmentReading& env,
                                  const ReservoirReading& reservoir,
                                  const RainGateStatus& rain,
                                  const IrrigationController& irrigation,
                                   uint32_t nowMs) const;
  void buildSoilTankScreen(char lines[Config::LCD_ROWS][Config::LCD_COLS + 1],
                           const SoilZoneStatus soil[3],
                           const ReservoirReading& reservoir) const;

#if defined(USE_LIQUIDCRYSTAL_I2C_FALLBACK)
  LiquidCrystal_I2C lcd_{0x27, Config::LCD_COLS, Config::LCD_ROWS};
#else
  hd44780_I2Cexp lcd_;
#endif

  bool     lcdReady_            = false;
  uint8_t  detectedI2cAddr_     = 0x00;
  uint8_t  currentPage_         = 0;
  uint32_t lastPageSwitchAtMs_  = 0;
  char     displayedRows_[Config::LCD_ROWS][Config::LCD_COLS + 1] = {{0}};

  bool     tempOverlayActive_   = false;
  uint32_t tempOverlayUntilMs_  = 0;
  char     tempOverlayRows_[Config::LCD_ROWS][Config::LCD_COLS + 1] = {{0}};
};
