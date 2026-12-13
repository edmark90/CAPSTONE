/**
 * @file SmartPlantCare.ino
 * @brief Complete Production ESP32 Firmware for Smart Plant Care V3.2 (Dual-Core RTOS Edition)
 *
 * AUTHORITATIVE GPIO ASSIGNMENT TABLE (DO NOT MODIFY):
 * - 16x2 / 20x4 I2C LCD SDA   : GPIO21 (via 3.3V<->5V bidirectional I2C level shifter)
 * - 16x2 / 20x4 I2C LCD SCL   : GPIO22 (via 3.3V<->5V bidirectional I2C level shifter)
 * - Rain Sensor DO            : GPIO32 (3.3V logic input)
 * - Buzzer                    : GPIO18 (NPN/MOSFET driver recommended)
 * - LDR Light Sensor          : GPIO36 (ADC1_CH0 input-only, 12-bit 0..4095)
 * - DHT22 Temp & Humidity     : GPIO4  (3.3V pull-up)
 * - Tomato Soil Moisture      : GPIO34 (ADC1_CH6 input-only)
 * - Chili Soil Moisture       : GPIO35 (ADC1_CH7 input-only)
 * - Eggplant Soil Moisture    : GPIO33 (ADC1_CH5)
 * - Ultrasonic TRIG           : GPIO16 (Output)
 * - Ultrasonic ECHO           : GPIO17 (Input — MUST use 5V->3.3V divider if 5V HC-SR04)
 * - Tomato Solenoid Relay IN1 : GPIO25 (Output — COM/NO, normally OFF)
 * - Chili Solenoid Relay IN2  : GPIO26 (Output — COM/NO, normally OFF)
 * - Eggplant Solenoid Relay IN3: GPIO27 (Output — COM/NO, normally OFF)
 * - Water Pump Relay IN4      : GPIO23 (Output — COM/NO, normally OFF)
 *
 * DUAL-CORE REAL-TIME ARCHITECTURE:
 * - Core 1 (`loop()`): 100% locally authoritative control — 25ms safety interlocks, 50ms
 *   irrigation state machine, 15ms buzzer, sensors, 16x2/20x4 I2C LCD, and Serial CLI.
 *   ZERO HTTP, TLS, DNS, or synchronous Wi-Fi calls ever execute on Core 1!
 * - Core 0 (`spc_net_worker`): Isolated FreeRTOS worker handling Wi-Fi reconnect, NTP,
 *   Firebase RTDB REST sync, and Firebase forecasts via non-blocking POD mailboxes.
 */

#include <Arduino.h>
#include <math.h>
#include <string.h>
#include "BuzzerManager.h"
#include "Config.h"
#include "AutoIrrigationSettings.h"
#include "DiagnosticsManager.h"
#include "EnvironmentalSensors.h"
#include "EventNotificationManager.h"
#include "FirebaseClientManager.h"
#include "IrrigationController.h"
#include "LcdManager.h"
#include "Models.h"
#include "Pins.h"
#include "ProvisioningPairingManager.h"
#include "RainWeatherManager.h"
#include "RelayController.h"
#include "ReservoirManager.h"
#include "SecretsTemplate.h"
#include "SoilMoistureManager.h"

namespace {

RuntimeConfig              gRuntimeConfig;
RelayController            gRelays;
BuzzerManager              gBuzzer;
EventNotificationManager   gEvents;
ProvisioningPairingManager gProvisioning;
EnvironmentalSensors       gEnvSensors;
SoilMoistureManager        gSoil;
RainWeatherManager         gRainWeather;
ReservoirManager           gReservoir;
IrrigationController       gIrrigation;
LcdManager                 gLcd;
FirebaseClientManager      gFirebase;
DiagnosticsManager         gDiagnostics;

// Core 1 nonblocking scheduler timestamps
uint32_t gLastBuzzerMs       = 0;
uint32_t gLastSafetyMs       = 0;
uint32_t gLastIrrigationMs   = 0;
uint32_t gLastRainMs         = 0;
uint32_t gLastLcdMs          = 0;
uint32_t gLastDhtMs          = 0;
uint32_t gLastReservoirMs    = 0;
uint32_t gLastSoilMs         = 0;
uint32_t gLastLdrMs          = 0;
uint32_t gLastSnapshotPushMs = 0;
uint32_t gLastDiagnosticsMs  = 0;

// Transition trackers so Core 0 publishes state changes immediately
IrrigationState      gPrevSnapIrrState      = IrrigationState::BOOT_SAFE;
RainIntegrationState gPrevSnapRainIntState  = RainIntegrationState::NORMAL;
ReservoirSystemState gPrevSnapResSysState   = ReservoirSystemState::SENSOR_FAULT;
bool                 gPrevSnapRainRawWet    = false;
bool                 gPrevSnapPumpOn        = false;
OwnershipState       gPrevSnapOwnership     = OwnershipState::UNCLAIMED;
CloudConfigUpdate    gDeferredConfigUpdate;

void applyCloudConfigUpdate(const CloudConfigUpdate& cfgUpd) {
  const bool calibrationChanged =
      (fabsf(cfgUpd.cfg.reservoirFullGapIn - gRuntimeConfig.reservoirFullGapIn) > 0.001f) ||
      (fabsf(cfgUpd.cfg.reservoirEmptyGapIn - gRuntimeConfig.reservoirEmptyGapIn) > 0.001f) ||
      (fabsf(cfgUpd.cfg.reservoirRecoverPct - gRuntimeConfig.reservoirRecoverPct) > 0.001f) ||
      (cfgUpd.cfg.rainWetIsLow != gRuntimeConfig.rainWetIsLow) ||
      (cfgUpd.cfg.zones[0].dryRaw != gRuntimeConfig.zones[0].dryRaw) ||
      (cfgUpd.cfg.zones[0].wetRaw != gRuntimeConfig.zones[0].wetRaw) ||
      (cfgUpd.cfg.zones[1].dryRaw != gRuntimeConfig.zones[1].dryRaw) ||
      (cfgUpd.cfg.zones[1].wetRaw != gRuntimeConfig.zones[1].wetRaw) ||
      (cfgUpd.cfg.zones[2].dryRaw != gRuntimeConfig.zones[2].dryRaw) ||
      (cfgUpd.cfg.zones[2].wetRaw != gRuntimeConfig.zones[2].wetRaw);

  RuntimeConfig next = cfgUpd.cfg;
  if (!AutoIrrigationSettings::save(next)) {
    next.autoIrrigationEnabled = false;
    next.autoIrrigationRequestId[0] = '\0';
    Serial.println(F("[CONFIG] Cannot persist irrigation mode; Auto disabled, acknowledgment withheld."));
  }
  gRuntimeConfig = next;
  gRainWeather.setWetIsLow(gRuntimeConfig.rainWetIsLow);
  gBuzzer.setMuted(gRuntimeConfig.buzzerMuted);
  if (cfgUpd.hasPhysicalLoadsField) {
    if (cfgUpd.physicalLoadsEnabled || !gRelays.isPumpOn()) {
      gRelays.setPhysicalLoadsEnabled(cfgUpd.physicalLoadsEnabled, "applyCloudConfigUpdate");
    }
  }
  if (calibrationChanged) {
    gProvisioning.saveHardwareCalibration(gRuntimeConfig);
  }
}

void buildCore1Snapshot(uint32_t nowMs, Core1ToCore0Snapshot& outSnap) {
  outSnap.initialized = true;
  outSnap.capturedAtMs = nowMs;
  outSnap.portalOrWifiTestBusy =
      gProvisioning.isSetupApActive() ||
      gProvisioning.isWifiTestInProgress() ||
      gProvisioning.isPendingApShutdown();
  outSnap.hasWifiCredentials = gProvisioning.hasWifiCredentials();
  snprintf(outSnap.wifiSsid, sizeof(outSnap.wifiSsid), "%s", gProvisioning.wifiSsid());
  snprintf(outSnap.wifiPassword, sizeof(outSnap.wifiPassword), "%s", gProvisioning.wifiPassword());
  snprintf(outSnap.deviceId, sizeof(outSnap.deviceId), "%s", gProvisioning.deviceId());
  snprintf(outSnap.bootId, sizeof(outSnap.bootId), "%s", gProvisioning.bootId());
  snprintf(outSnap.displayName, sizeof(outSnap.displayName), "%s", gProvisioning.displayName());
  snprintf(outSnap.deviceAuthSecret, sizeof(outSnap.deviceAuthSecret), "%s", gProvisioning.deviceAuthSecret());

  outSnap.ownershipState            = gProvisioning.ownershipState();
  outSnap.ownershipEpoch            = gProvisioning.ownershipEpoch();
  outSnap.lastPairedAtMs            = gProvisioning.lastPairedAtMs();
  outSnap.wifiVerifiedMarkerPending = gProvisioning.isWifiVerifiedMarkerPending();
  outSnap.resetAckPendingToCloud    = gProvisioning.isResetAckPendingToCloud();
  outSnap.pendingResetTargetEpoch   = gProvisioning.pendingResetTargetEpoch();

  const IrrigationState curIrrState = gIrrigation.state();
  outSnap.actuatorBusy =
      gRelays.isPumpOn() ||
      (gRelays.activeValveZone() != CropZoneId::NONE) ||
      (curIrrState == IrrigationState::QUEUED ||
       curIrrState == IrrigationState::OPENING_SELECTED_VALVE ||
       curIrrState == IrrigationState::PUMP_WATERING ||
       curIrrState == IrrigationState::PUMP_STOPPING ||
       curIrrState == IrrigationState::CLOSING_VALVE);

  outSnap.cfg       = gRuntimeConfig;
  outSnap.env       = gEnvSensors.reading();
  const SoilZoneStatus* allSoil = gSoil.allStatuses();
  outSnap.soil[0]   = allSoil[0];
  outSnap.soil[1]   = allSoil[1];
  outSnap.soil[2]   = allSoil[2];
  outSnap.reservoir = gReservoir.reading();
  outSnap.rain      = gRainWeather.rainStatus();
  outSnap.weather   = gRainWeather.weather();

  outSnap.reportedZone = (gRelays.activeValveZone() != CropZoneId::NONE)
                             ? gRelays.activeValveZone()
                             : gIrrigation.activeZone();
  outSnap.pumpOn                  = gRelays.isPumpOn();
  outSnap.irrState                = curIrrState;
  for (uint8_t i = 0; i < 3; ++i) {
    outSnap.soakRemainingMs[i] = gIrrigation.zoneSoakRemainingMs(static_cast<CropZoneId>(i), nowMs);
  }
  outSnap.activePumpElapsedSec    = gIrrigation.activePumpElapsedSec(nowMs);
  outSnap.activePumpRemainingSec  = gIrrigation.activePumpRemainingSec(nowMs);
  outSnap.activeTargetDurationSec = gIrrigation.activeTargetDurationSec();
  outSnap.activeRunIsManual       = gIrrigation.isActiveRunManual();
  snprintf(outSnap.activeCommandId, sizeof(outSnap.activeCommandId), "%s", gIrrigation.activeCommandId());
  snprintf(outSnap.lastAbortReason, sizeof(outSnap.lastAbortReason), "%s", gIrrigation.lastAbortReason());
  outSnap.emergencyStop           = gIrrigation.isEmergencyStopped();
  outSnap.faultLockout            = gIrrigation.isFaultLocked();
  outSnap.physicalLoadsEnabled    = gRelays.isPhysicalLoadsEnabled();
  outSnap.lcdAddr                 = gLcd.detectedAddress();
  outSnap.diag                    = gDiagnostics.metrics();

  outSnap.hasPendingReports = gIrrigation.hasPendingCommandReports();
  gIrrigation.copyProcessedCommandIds(outSnap.processedCmdIds);
}

void serviceCore0InboundMailboxes(uint32_t nowMs) {
  // 1. Wi-Fi connect beep notification from Core 0
  if (gFirebase.consumeWifiConnectedBeep()) {
    gBuzzer.clearEventLatch(BuzzerEventId::WIFI_CONNECTED_SUCCESS);
    gBuzzer.triggerEventTransition(BuzzerEventId::WIFI_CONNECTED_SUCCESS);
  }

  // 2. CLAIM_PENDING wifiVerifiedEpoch stamp confirmation
  if (gFirebase.consumeWifiVerifiedMarkerSent()) {
    gProvisioning.markWifiVerifiedMarkerSent();
  }

  // 3. RESET_PENDING backend acknowledgment completion
  if (gFirebase.consumeResetAckCompleted()) {
    gProvisioning.finalizeLocalUnclaimAndEnterSetup(gRuntimeConfig, true, &gIrrigation, &gLcd);
  }

  // 4. Cloud /meta ownership updates
  CloudMetaUpdate metaUpd;
  if (gFirebase.popCloudMetaUpdate(metaUpd)) {
    if (metaUpd.metaMissingConfirmed) {
      if (gProvisioning.ownershipState() == OwnershipState::OWNED) {
        Serial.println(F("[PROV] Confirmed Firebase /meta deleted across 2 checks — releasing local OWNED state & re-opening SPC-SETUP!"));
        gProvisioning.initiateResetPendingLifecycle(
            gProvisioning.ownershipEpoch(), gRelays, gIrrigation, gBuzzer, gEvents);
        gProvisioning.finalizeLocalUnclaimAndEnterSetup(gRuntimeConfig, true, &gIrrigation, &gLcd);
      }
    } else if (metaUpd.resetRequired || strcmp(metaUpd.ownershipState, "RESET_PENDING") == 0) {
      gProvisioning.handleCloudMetaSnapshot(
          "RESET_PENDING", metaUpd.ownershipEpoch, true,
          gRuntimeConfig, gRelays, gIrrigation, gBuzzer, gEvents, gLcd);
    } else if (strcmp(metaUpd.ownershipState, "OWNED") == 0 && metaUpd.hasRealOwner) {
      if (strlen(metaUpd.displayName) > 0 &&
          strcmp(metaUpd.displayName, gProvisioning.displayName()) != 0) {
        gProvisioning.saveDisplayName(metaUpd.displayName);
      }
      const uint32_t adoptEpoch = (metaUpd.ownershipEpoch > 0)
                                      ? metaUpd.ownershipEpoch
                                      : gProvisioning.ownershipEpoch();
      gProvisioning.handleCloudMetaSnapshot(
          "OWNED", adoptEpoch, false,
          gRuntimeConfig, gRelays, gIrrigation, gBuzzer, gEvents, gLcd);
    } else if (gProvisioning.ownershipState() != OwnershipState::CLAIM_PENDING) {
      if (gProvisioning.ownershipState() == OwnershipState::OWNED) {
        // Respect ownershipEpoch guard on UNCLAIMED so stale snapshots never wipe owner Wi-Fi!
        if (strcmp(metaUpd.ownershipState, "UNCLAIMED") == 0 &&
            metaUpd.ownershipEpoch <= gProvisioning.ownershipEpoch()) {
          Serial.printf("[PROV] Ignoring stale UNCLAIMED /meta (cloudEpoch=%lu <= localEpoch=%lu).\n",
                        static_cast<unsigned long>(metaUpd.ownershipEpoch),
                        static_cast<unsigned long>(gProvisioning.ownershipEpoch()));
        } else {
          Serial.printf("[PROV] Cloud /meta has NO owner (state=%s) — releasing local OWNED state & re-opening SPC-SETUP!\n",
                        metaUpd.ownershipState);
          const uint32_t targetEp = (metaUpd.ownershipEpoch > gProvisioning.ownershipEpoch())
                                        ? metaUpd.ownershipEpoch
                                        : gProvisioning.ownershipEpoch();
          gProvisioning.initiateResetPendingLifecycle(
              targetEp, gRelays, gIrrigation, gBuzzer, gEvents);
          if (strcmp(metaUpd.ownershipState, "OWNED") != 0) {
            gProvisioning.finalizeLocalUnclaimAndEnterSetup(gRuntimeConfig, true, &gIrrigation, &gLcd);
          }
        }
      } else {
        gProvisioning.handleCloudMetaSnapshot(
            metaUpd.ownershipState, metaUpd.ownershipEpoch, metaUpd.resetRequired,
            gRuntimeConfig, gRelays, gIrrigation, gBuzzer, gEvents, gLcd);
      }
    }
  }

  // 5. Cloud /config threshold & calibration updates
  //    Defer non-safety config adoption while an irrigation cycle is actively executing so
  //    cloud syncs NEVER disturb active timers, thresholds, or relay states mid-pulse!
  CloudConfigUpdate cfgUpd;
  if (gFirebase.popCloudConfigUpdate(cfgUpd)) {
    if (gIrrigation.isIrrigationCycleActive()) {
      // Auto OFF is a safety restriction, not a deferred tuning change.
      if (!cfgUpd.cfg.autoIrrigationEnabled) {
        gRuntimeConfig.autoIrrigationEnabled = false;
        const bool saved = AutoIrrigationSettings::save(cfgUpd.cfg);
        snprintf(gRuntimeConfig.autoIrrigationRequestId, sizeof(gRuntimeConfig.autoIrrigationRequestId),
                 "%s", saved ? cfgUpd.cfg.autoIrrigationRequestId : "");
      }
      if (cfgUpd.hasPhysicalLoadsField && !cfgUpd.physicalLoadsEnabled) {
        gRuntimeConfig.physicalLoadsEnabled = false;  // Immediate safe-stop via 25ms interlocks
      }
      gDeferredConfigUpdate = cfgUpd;
      gDeferredConfigUpdate.pending = true;
    } else {
      applyCloudConfigUpdate(cfgUpd);
    }
  } else if (gDeferredConfigUpdate.pending && !gIrrigation.isIrrigationCycleActive()) {
    CloudConfigUpdate pendingCfg = gDeferredConfigUpdate;
    gDeferredConfigUpdate.pending = false;
    applyCloudConfigUpdate(pendingCfg);
  }

  // 6. Cloud /weather updates
  CloudWeatherUpdate wxUpd;
  if (gFirebase.popCloudWeatherUpdate(wxUpd)) {
    gRainWeather.updateWeatherSnapshot(wxUpd.valid,
                                       wxUpd.probabilityPct,
                                       wxUpd.fetchedAtEpochMs,
                                       wxUpd.validUntilEpochMs,
                                       nowMs,
                                       wxUpd.windowLabel,
                                       wxUpd.locationName);
  }

  // 7. Drain inbound commands immediately on Core 1 (STOP_WATERING already prioritized first!)
  CommandRequest cmd;
  const uint64_t nowEpochMs = gFirebase.currentEpochMs();
  bool handledAnyCmd = false;
  while (gFirebase.popInboundCommand(cmd)) {
    gIrrigation.handleCommand(cmd,
                              nowMs,
                              nowEpochMs,
                              gProvisioning.ownershipEpoch(),
                              gRuntimeConfig,
                              gProvisioning.ownershipState());
    handledAnyCmd = true;
  }
  if (handledAnyCmd) {
    if (gIrrigation.consumeMuteBuzzerRequested()) {
      gRuntimeConfig.buzzerMuted = true;
      gFirebase.requestBuzzerMuteSync(true);
    }
    // Push updated processedCmdIds, active state, AND stage ACCEPTED/REJECTED report to Core 0 IMMEDIATELY!
    Core1ToCore0Snapshot snap;
    buildCore1Snapshot(nowMs, snap);
    gFirebase.pushCore1Snapshot(snap, true);
    gFirebase.stageOutboundQueues(gEvents, gIrrigation, gDiagnostics.metrics());
    gLastSnapshotPushMs = nowMs;
  }
}

}  // namespace

void setup() {
  // 1. FIRST MICROSECOND SAFETY: Preload inactive relay latches BEFORE any other init
  gRelays.begin(Config::RELAY_ACTIVE_LOW, Config::ENABLE_PHYSICAL_LOAD_OUTPUTS);

  Serial.begin(115200);
  delay(50);
  Serial.println();
  Serial.println(F("======================================================================"));
  Serial.printf(" Smart Plant Care Firmware %s (%s)\n",
                Config::FIRMWARE_VERSION,
                Config::HARDWARE_REVISION);
  Serial.printf(" Physical Load Outputs Default: %s\n",
                Config::ENABLE_PHYSICAL_LOAD_OUTPUTS ? "ENABLED" : "DISABLED (BENCH SAFE)");
  Serial.println(F("======================================================================"));

  // 2. Initialize Buzzer
  gBuzzer.begin(Config::BUZZER_IS_PASSIVE);

  // 3. Load NVS Provisioning, Ownership State/Epoch, and Persisted Calibration
  gProvisioning.begin(gRuntimeConfig);
  gRelays.setPhysicalLoadsEnabled(gRuntimeConfig.physicalLoadsEnabled);
  gEvents.begin(gProvisioning.deviceId(),
                gProvisioning.bootId(),
                gProvisioning.ownershipEpoch());

  // 4. Initialize I2C LCD on GPIO21 (SDA) / GPIO22 (SCL) (16x2 default; 20x4 supported via Config.h)
  gLcd.begin();

  // 5. Initialize All Sensor Managers
  gEnvSensors.begin();
  gSoil.begin();
  gRainWeather.begin(gRuntimeConfig.rainWetIsLow);
  gReservoir.begin();

  // 6. Initialize Irrigation Controller & Diagnostics
  gIrrigation.begin(&gRelays, &gSoil, &gReservoir, &gRainWeather, &gBuzzer, &gEvents,
                    gProvisioning.ownershipState());
  gIrrigation.setBootId(gProvisioning.bootId());
  gDiagnostics.begin();

  // Report if previous watering run was interrupted by brownout/watchdog/reset
  if (gIrrigation.wasBootInterruptedWatering()) {
    gDiagnostics.metrics().bootInterruptedWatering = true;
    char resetMsg[144];
    snprintf(resetMsg, sizeof(resetMsg),
             "ESP32 restarted (%s) while watering %s. All valves and pump restored to safe OFF.",
             gDiagnostics.metrics().resetReasonStr,
             cropZoneTitleName(gIrrigation.bootInterruptedZone()));
    gEvents.enqueueEvent("POWER_OR_RELAY_FAULT",
                         EventSeverity::CRITICAL,
                         "Reset During Watering",
                         resetMsg,
                         cropZoneSlug(gIrrigation.bootInterruptedZone()));
  }

  // 7. Initial synchronous baseline sensor sample before entering loop()
  gReservoir.seedInitialPings();
  const uint32_t nowMs = millis();
  gRainWeather.sampleRainSensor(nowMs, gRuntimeConfig);
  gRainWeather.evaluateRainGate(nowMs, gRuntimeConfig, gBuzzer, gEvents);
  const char* bootOtherRestr =
      gIrrigation.nonReservoirRestrictionReason(gRuntimeConfig, gProvisioning.ownershipState());
  gReservoir.sampleAndEvaluate(nowMs, gRuntimeConfig, gBuzzer, gEvents, bootOtherRestr);
  gSoil.sampleAllZones(nowMs, gRuntimeConfig, gEvents);
  gEnvSensors.sampleLdr(nowMs, gRuntimeConfig, gBuzzer, gEvents);

  // 8. Seed initial Core 1 snapshot and launch isolated Core 0 network worker task
  gFirebase.begin(&gProvisioning);
  Core1ToCore0Snapshot initSnap;
  buildCore1Snapshot(nowMs, initSnap);
  gFirebase.pushCore1Snapshot(initSnap, false);
  gFirebase.startBackgroundWorkerTask();

  // Short boot ready chirp
  gBuzzer.triggerEventTransition(BuzzerEventId::BOOT_READY_CHIRP);
}

void loop() {
  const uint32_t nowMs = millis();

  // ─── 1. Nonblocking Portal, Serial CLI & Core 0 Mailbox Drain (ZERO I/O BLOCK) ───
  gProvisioning.serviceProvisioningPortal(nowMs,
                                          gRuntimeConfig,
                                          gRelays,
                                          gIrrigation,
                                          gBuzzer,
                                          gEvents,
                                          gLcd);
  gDiagnostics.pollSerialCli(nowMs,
                             gRuntimeConfig,
                             gProvisioning,
                             gEnvSensors,
                             gSoil,
                             gReservoir,
                             gRainWeather,
                             gRelays,
                             gIrrigation,
                             gBuzzer,
                             gEvents,
                             gLcd);

  gIrrigation.setNetworkOnline(WiFi.status() == WL_CONNECTED && gFirebase.isFirebaseAuthenticated() &&
                               gFirebase.hasVerifiedCloudMeta() &&
                               uint32_t(nowMs - gFirebase.lastSyncUptimeMs()) < CommandProtocol::TTL_MS);
  serviceCore0InboundMailboxes(nowMs);
  gIrrigation.setOwnershipEpoch(gProvisioning.ownershipEpoch());
  gIrrigation.updateWallClockEpochMs(gFirebase.currentEpochMs());

  // ─── 2. Nonblocking Buzzer Scheduler (15 ms) ───────────────────────────────
  if (nowMs - gLastBuzzerMs >= Config::INTERVAL_BUZZER_MS) {
    gLastBuzzerMs = nowMs;
    gBuzzer.service(nowMs);
  }

  // ─── 3. Fast Hardware Safety & Interlock Loop (25 ms — HIGHEST PRIORITY) ───
  if (nowMs - gLastSafetyMs >= Config::INTERVAL_SAFETY_MS) {
    gLastSafetyMs = nowMs;
    gDiagnostics.recordSafetyLoopExecution(nowMs);
    gIrrigation.serviceSafetyInterlocks(
        nowMs, gRuntimeConfig, gProvisioning.ownershipState());
  }

  // ─── 4. Rain Sensor DO Sampling & Scenarios A-E State Machine (200 ms) ─────
  if (nowMs - gLastRainMs >= Config::INTERVAL_RAIN_MS) {
    gLastRainMs = nowMs;
    gRainWeather.sampleRainSensor(nowMs, gRuntimeConfig);
    const bool newlyLatchedRain = gRainWeather.evaluateRainGate(
        nowMs, gRuntimeConfig, gBuzzer, gEvents);
    if (newlyLatchedRain) {
      gIrrigation.serviceSafetyInterlocks(
          nowMs, gRuntimeConfig, gProvisioning.ownershipState());
    }
  }

  // ─── 5. Locally Authoritative Irrigation State Machine (50 ms) ─────────────
  if (nowMs - gLastIrrigationMs >= Config::INTERVAL_IRRIGATION_MS) {
    gLastIrrigationMs = nowMs;
    gIrrigation.advanceStateMachine(
        nowMs, gRuntimeConfig, gProvisioning.ownershipState());
  }

  // ─── 6. Ultrasonic 7-Inch Water Reservoir Manager (Non-blocking pings >=100ms, eval 2500ms) ─
  // Never pause ultrasonic reservoir sampling while pump is running (even if CLI testwifi is active).
  const bool softApWifiTestActive = gProvisioning.isWifiTestInProgress();
  if (!softApWifiTestActive || gRelays.isPumpOn()) {
    gReservoir.serviceUltrasonicPing(nowMs);
  }
  if ((!softApWifiTestActive || gRelays.isPumpOn()) &&
      (nowMs - gLastReservoirMs >= Config::INTERVAL_RESERVOIR_MS)) {
    gLastReservoirMs = nowMs;
    const char* otherRestr =
        gIrrigation.nonReservoirRestrictionReason(gRuntimeConfig, gProvisioning.ownershipState());
    const bool pumpBlocked = gReservoir.sampleAndEvaluate(
        nowMs, gRuntimeConfig, gBuzzer, gEvents, otherRestr);
    if (pumpBlocked) {
      gIrrigation.serviceSafetyInterlocks(
          nowMs, gRuntimeConfig, gProvisioning.ownershipState());
    }
  }
  // Sync physicalLoadsEnabled once pump has safely stopped
  if (!gRuntimeConfig.physicalLoadsEnabled &&
      gRelays.isPhysicalLoadsEnabled() &&
      !gRelays.isPumpOn() &&
      gRelays.activeValveZone() == CropZoneId::NONE) {
    gRelays.setPhysicalLoadsEnabled(false);
  }

  // ─── 7. DHT22 Temperature & Humidity Monitor (2500 ms) ─────────────────────
  if (!softApWifiTestActive && (nowMs - gLastDhtMs >= Config::INTERVAL_DHT_MS)) {
    gLastDhtMs = nowMs;
    gEnvSensors.sampleDht22(nowMs, gRuntimeConfig, gBuzzer, gEvents);
  }

  // ─── 8. 3-Zone Capacitive Soil Moisture Monitor (3000 ms) ──────────────────
  if (!softApWifiTestActive && (nowMs - gLastSoilMs >= Config::INTERVAL_SOIL_MS)) {
    gLastSoilMs = nowMs;
    gSoil.sampleAllZones(nowMs, gRuntimeConfig, gEvents);
  }

  // ─── 9. LDR Relative Brightness Monitor (5000 ms) ──────────────────────────
  if (!softApWifiTestActive && (nowMs - gLastLdrMs >= Config::INTERVAL_LDR_MS)) {
    gLastLdrMs = nowMs;
    gEnvSensors.sampleLdr(nowMs, gRuntimeConfig, gBuzzer, gEvents);
  }

  // ─── 10. Flicker-Free 16x2 / 20x4 I2C LCD Refresh & Priority (500 ms) ──────
  if (nowMs - gLastLcdMs >= Config::INTERVAL_LCD_REFRESH_MS) {
    gLastLcdMs = nowMs;
    gLcd.update(nowMs,
                gRuntimeConfig,
                gProvisioning.ownershipState(),
                gFirebase.isWifiConnected(),
                gFirebase.isFirebaseAuthenticated(),
                gFirebase.lastSyncUptimeMs(),
                gEnvSensors.reading(),
                gSoil.allStatuses(),
                gReservoir.reading(),
                gRainWeather.rainStatus(),
                gRainWeather.weather(),
                gIrrigation,
                gProvisioning.displayName(),
                gProvisioning.isWifiTestInProgress(),
                gProvisioning.pendingWifiSsid(),
                gProvisioning.deviceId());
  }

  // ─── 11. Non-Blocking Snapshot & Queue Handoff to Core 0 (< 30 us) ─────────
  const IrrigationState      curIrrState     = gIrrigation.state();
  const RainIntegrationState curRainIntState = gRainWeather.rainStatus().integrationState;
  const ReservoirSystemState curResSysState  = gReservoir.reading().sysState;
  const bool                 curRainRawWet   = gRainWeather.rainStatus().rawWet;
  const bool                 curPumpOn       = gRelays.isPumpOn();
  const OwnershipState       curOwnership    = gProvisioning.ownershipState();

  const bool urgentStateTransition =
      (curIrrState != gPrevSnapIrrState) ||
      (curRainIntState != gPrevSnapRainIntState) ||
      (curResSysState != gPrevSnapResSysState) ||
      (curRainRawWet != gPrevSnapRainRawWet) ||
      (curPumpOn != gPrevSnapPumpOn) ||
      (curOwnership != gPrevSnapOwnership);

  if (urgentStateTransition || (nowMs - gLastSnapshotPushMs >= 100UL)) {
    gLastSnapshotPushMs   = nowMs;
    gPrevSnapIrrState     = curIrrState;
    gPrevSnapRainIntState = curRainIntState;
    gPrevSnapResSysState  = curResSysState;
    gPrevSnapRainRawWet   = curRainRawWet;
    gPrevSnapPumpOn       = curPumpOn;
    gPrevSnapOwnership    = curOwnership;

    gDiagnostics.updatePeriodicMetrics(nowMs, gEvents);
    Core1ToCore0Snapshot snap;
    buildCore1Snapshot(nowMs, snap);
    gFirebase.pushCore1Snapshot(snap, urgentStateTransition);
  }

  gFirebase.stageOutboundQueues(gEvents, gIrrigation, gDiagnostics.metrics());

  // ─── 12. Periodic Heap & Uptime Health Summary (60 s) ──────────────────────
  if (nowMs - gLastDiagnosticsMs >= Config::INTERVAL_DIAGNOSTICS_MS) {
    gLastDiagnosticsMs = nowMs;
    gDiagnostics.updatePeriodicMetrics(nowMs, gEvents);
  }
}
