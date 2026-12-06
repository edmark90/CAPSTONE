#pragma once
/**
 * @file FirebaseClientManager.h
 * @brief Dual-Core FreeRTOS Isolated Network Worker (Core 0): Non-blocking Wi-Fi reconnect
 *        with async channel scanning & progressive backoff, NTP, Firebase RTDB REST sync,
 *        credential-redacted logging, and direct Open-Meteo 3-hour weather fetcher.
 *
 * ARCHITECTURE:
 * - All Wi-Fi station reconnection, DNS, mbedTLS handshakes, Firebase RTDB REST calls, and
 *   Open-Meteo HTTPS requests execute on a dedicated Core 0 FreeRTOS worker task.
 * - Core 1 (`loop()`) communicates with Core 0 exclusively via POD snapshots and bounded
 *   mailboxes guarded by a sub-50us FreeRTOS mutex — guaranteeing ZERO network blocking of
 *   irrigation timing, emergency stop, reservoir checks, rain suspension, or relay control.
 */

#include <Arduino.h>
#include <ArduinoJson.h>
#include <HTTPClient.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <atomic>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/task.h>
#include "Config.h"
#include "CommandStream.h"
#include "EventNotificationManager.h"
#include "IrrigationController.h"
#include "Models.h"
#include "ProvisioningPairingManager.h"
#include "SecretsTemplate.h"

struct Core1ToCore0Snapshot {
  bool               initialized               = false;
  uint32_t           capturedAtMs              = 0;
  bool               portalOrWifiTestBusy      = false;
  bool               hasWifiCredentials        = false;
  char               wifiSsid[36]              = {0};
  char               wifiPassword[68]          = {0};
  char               deviceId[28]              = {0};
  char               bootId[28]                = {0};
  char               displayName[36]           = {0};
  char               deviceAuthSecret[48]      = {0};
  OwnershipState     ownershipState            = OwnershipState::UNCLAIMED;
  uint32_t           ownershipEpoch            = 0;
  uint32_t           lastPairedAtMs            = 0;
  bool               wifiVerifiedMarkerPending = false;
  bool               resetAckPendingToCloud    = false;
  uint32_t           pendingResetTargetEpoch   = 0;
  bool               actuatorBusy              = false;

  RuntimeConfig      cfg;
  EnvironmentReading env;
  SoilZoneStatus     soil[3];
  ReservoirReading   reservoir;
  RainGateStatus     rain;
  WeatherSnapshot    weather;

  CropZoneId         reportedZone              = CropZoneId::NONE;
  bool               pumpOn                    = false;
  IrrigationState    irrState                  = IrrigationState::BOOT_SAFE;
  uint32_t           activePumpElapsedSec      = 0;
  uint32_t           activePumpRemainingSec    = 0;
  uint32_t           activeTargetDurationSec   = 0;
  bool               activeRunIsManual         = false;
  char               activeCommandId[40]       = {0};
  char               lastAbortReason[80]       = "NONE";
  bool               emergencyStop             = false;
  bool               faultLockout              = false;
  bool               physicalLoadsEnabled      = true;
  uint8_t            lcdAddr                   = 0;
  DiagnosticsMetrics diag;

  bool               hasPendingReports         = false;
  char               processedCmdIds[Config::PROCESSED_CMD_RING_SIZE][40] = {{0}};
};

struct CloudMetaUpdate {
  bool     pending              = false;
  bool     metaMissingConfirmed = false;
  char     ownershipState[20]   = {0};
  char     ownerUid[48]         = {0};
  bool     hasRealOwner         = false;
  uint32_t ownershipEpoch       = 0;
  bool     resetRequired        = false;
  char     displayName[36]      = {0};
};

struct CloudConfigUpdate {
  bool          pending               = false;
  RuntimeConfig cfg;
  bool          hasPhysicalLoadsField = false;
  bool          physicalLoadsEnabled  = true;
};

struct CloudWeatherUpdate {
  bool     pending            = false;
  bool     valid              = false;
  int      probabilityPct     = -1;
  uint64_t fetchedAtEpochMs   = 0;
  uint64_t validUntilEpochMs  = 0;
  uint32_t receivedAtMs       = 0;
  char     windowLabel[24]    = "NEXT 3 H";
  char     locationName[48]   = {0};
};

class FirebaseClientManager {
 public:
  void begin(ProvisioningPairingManager* provisioning);
  void startBackgroundWorkerTask();

  // ─── Core 1 Non-Blocking Mailbox API (< 30 us mutex hold, ZERO I/O) ────────
  void pushCore1Snapshot(const Core1ToCore0Snapshot& snap, bool forceImmediateTelemetry);
  void stageOutboundQueues(EventNotificationManager& events,
                           IrrigationController& irrigation,
                           DiagnosticsMetrics& ioDiag);

  bool popInboundCommand(CommandRequest& outCmd);
  bool popCloudMetaUpdate(CloudMetaUpdate& outMeta);
  bool popCloudConfigUpdate(CloudConfigUpdate& outCfg);
  bool popCloudWeatherUpdate(CloudWeatherUpdate& outWeather);

  bool consumeWifiConnectedBeep();
  bool consumeWifiVerifiedMarkerSent();
  bool consumeResetAckCompleted();
  void requestBuzzerMuteSync(bool muted);

  bool     isWifiConnected() const { return wifiConnectedFlag_; }
  bool     isFirebaseAuthenticated() const { return authReadyFlag_; }
  bool     hasVerifiedCloudMeta() const { return cloudMetaVerifiedThisBoot_; }
  uint32_t lastSyncUptimeMs() const { return lastSuccessfulSyncMs_; }
  uint64_t currentEpochMs() const;

  static String redactUrlForLog(const String& url);

 private:
  enum class StagedStatus : uint8_t {
    EMPTY            = 0,
    READY_FOR_CORE0  = 1,
    SENT_OK          = 2,
    FAILED_TRANSIENT = 3,
    FAILED_PERMANENT = 4
  };

  static void workerTaskTrampoline(void* arg);
  void        workerLoop();

  void   serviceNetworkAndTimeCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   abortAsyncScanIfActive();
  void   resetRtdbConnection();
  bool   ensureValidAuth(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  bool   requestCustomTokenAndSignIn(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  bool   requestAnonymousOrSparkAuth(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  String buildRtdbUrl(const String& path) const;
  bool   sendResetAckToBackend(uint32_t nowMs, const Core1ToCore0Snapshot& snap);

  bool   publishStatusAndTelemetryCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  bool   flushStagedCommandReportCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   flushStagedEventCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   syncMetaNodeCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   syncWeatherNodeCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  bool   fetchOpenMeteoDirectAndCache(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   syncConfigNodeCore0(const Core1ToCore0Snapshot& snap);
  size_t syncPendingCommandsCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  static void receiveCommandStreamEvent(void* context, const String& payload, bool isPatch);
  void reconcileInterruptedCommand(const char* commandId, const Core1ToCore0Snapshot& snap);

  bool   isCmdInSnapshotProcessed(const Core1ToCore0Snapshot& snap, const char* cmdId) const;
  bool   enqueueInboundCommandFromCore0(const CommandRequest& cmd);

  bool   httpRequestJson(const char* method,
                         const String& url,
                         const String& payload,
                         String& outResponse,
                         bool actuatorBusy,
                         int* outHttpCode = nullptr);

  void   syncClockFromServerTimestamp(uint64_t serverEpochMs);
  bool   formatPhDateAndHour(uint64_t epochMs,
                             char* outDateKey,
                             size_t dateLen,
                             uint8_t& outHour) const;
  bool   formatPhDateHourAndMinute(uint64_t epochMs,
                                   char* outDateKey,
                                   size_t dateLen,
                                   uint8_t& outHour,
                                   uint16_t& outMinuteOfDay) const;
  bool   formatPhCutoffDate(uint64_t epochMs,
                            uint8_t keepDays,
                            char* outCutoffKey,
                            size_t cutoffLen) const;
  void   recordLiveSampleForHistoryCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   addSampleToAccumulator(HourlySensorAccumulator& acc,
                                uint64_t nowEpochMs,
                                const EnvironmentReading& env,
                                const SoilZoneStatus soil[3],
                                const ReservoirReading& reservoir,
                                const RainGateStatus& rain,
                                const WeatherSnapshot& weather);
  void   addSampleToMinuteAccumulator(MinuteSensorAccumulator& acc,
                                      uint64_t nowEpochMs,
                                      const EnvironmentReading& env,
                                      const SoilZoneStatus soil[3],
                                      const ReservoirReading& reservoir,
                                      const RainGateStatus& rain,
                                      const WeatherSnapshot& weather);
  void   populateMinuteJson(JsonObject minObj, const MinuteSensorAccumulator& acc) const;
  void   inspectExistingCloudHourOnReconnect(const char* dateKey,
                                             uint8_t hour,
                                             uint64_t nowEpochMs,
                                             const char* deviceId);
  bool   flushHourlyAccumulatorToRtdb(const char* deviceId,
                                      const char* dateKey,
                                      uint8_t hour,
                                      uint8_t segIdx,
                                      uint8_t gapCount,
                                      const HourlySensorAccumulator& segAcc,
                                      const HourlySensorAccumulator& hourAcc,
                                      const char* optMinDateKey = nullptr,
                                      const MinuteSensorAccumulator* optMinAcc = nullptr);
  bool   flushSingleMinuteToRtdb(const char* deviceId,
                                 const char* dateKey,
                                 const MinuteSensorAccumulator& minAcc);
  void   flushStagedIrrigationHistoryCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);
  void   pruneExpiredHistoryDaysIfDue(uint32_t nowMs,
                                      uint64_t nowEpochMs,
                                      const Core1ToCore0Snapshot& snap);
  void   serviceHistorySyncAndRetentionCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap);

  ProvisioningPairingManager* provisioning_                 = nullptr;
  SemaphoreHandle_t           mailboxMutex_                 = nullptr;
  TaskHandle_t                workerTaskHandle_             = nullptr;

  // Shared mailbox state (guarded by mailboxMutex_)
  Core1ToCore0Snapshot        latestSnap_;
  bool                        forceTelemetryFlag_           = false;
  CommandRequest              inboundCmds_[Config::INBOUND_CMD_QUEUE_CAPACITY];
  size_t                      inboundHead_                  = 0;
  size_t                      inboundTail_                  = 0;
  size_t                      inboundCount_                 = 0;

  CloudMetaUpdate             pendingMetaUpdate_;
  CloudConfigUpdate           pendingConfigUpdate_;
  CloudWeatherUpdate          pendingWeatherUpdate_;
  bool                        wifiConnectedBeepPending_     = false;
  bool                        wifiVerifiedMarkerSentEvent_  = false;
  bool                        resetAckCompletedEvent_       = false;
  bool                        pendingBuzzerMuteSync_        = false;
  bool                        pendingBuzzerMuteValue_       = false;

  CommandExecutionReport      stagedReport_;
  StagedStatus                stagedReportStatus_           = StagedStatus::EMPTY;
  DeviceEventRecord           stagedEvent_;
  StagedStatus                stagedEventStatus_            = StagedStatus::EMPTY;
  IrrigationHistoryRecord     stagedHistory_;
  StagedStatus                stagedHistoryStatus_          = StagedStatus::EMPTY;

  uint32_t                    syncSuccessDelta_             = 0;
  uint32_t                    syncFailDelta_                = 0;
  uint32_t                    wifiReconnectCountShared_     = 0;
  int8_t                      wifiRssiShared_               = -127;

  // Atomic status flags readable by Core 1
  std::atomic<bool>           wifiConnectedFlag_{false};
  std::atomic<bool>           authReadyFlag_{false};
  std::atomic<bool>           cloudMetaVerifiedThisBoot_{false};
  std::atomic<uint32_t>       lastSuccessfulSyncMs_{0};

  // Core 0 worker-private state
  bool                        wifiAttemptActive_            = false;
  bool                        wifiAsyncScanActive_          = false;
  uint32_t                    wifiAsyncScanStartedMs_       = 0;
  uint8_t                     wifiConnectAttemptNum_        = 0;
  uint32_t                    wifiConnectedAtMs_            = 0;
  uint32_t                    wifiDhcpWaitStartMs_          = 0;
  uint32_t                    lastWifiAttemptAtMs_          = 0;
  uint32_t                    wifiBackoffMs_                = Config::WIFI_RECONNECT_MIN_MS;
  bool                        ntpConfigured_                = false;
  bool                        firstTelemetryPublished_      = false;

  bool                        idTokenValid_                 = false;
  bool                        sparkDirectMode_              = false;
  bool                        anonAuthUnsupported_          = false;
  bool                        urgentMetaCheck_              = false;
  uint8_t                     consecutiveNullMetaCount_     = 0;
  String                      idToken_;
  uint32_t                    idTokenObtainedAtMs_          = 0;
  uint32_t                    lastAuthAttemptAtMs_          = 0;
  uint32_t                    lastDirectWeatherAtMs_        = 0;
  uint32_t                    lastDirectWeatherRetryMs_     = 0;
  uint8_t                     weatherDirectFailStreak_      = 0;
  uint64_t                    lastCloudWeatherFetched_      = 0;
  bool                        ownerLocationLoaded_          = false;
  bool                        weatherRefreshRequested_      = false;
  float                       deviceLat_                    = Secrets::DEFAULT_WEATHER_LATITUDE;
  float                       deviceLon_                    = Secrets::DEFAULT_WEATHER_LONGITUDE;
  char                        deviceLocationName_[48]       = "";

  uint32_t                    lastMetaPollAtMs_             = 0;
  uint32_t                    lastTelemetryAtMs_            = 0;
  CommandStream               commandStream_;
  JsonDocument                pendingCommandInbox_;
  bool                        commandInboxDirty_ = false;
  uint32_t                    lastCommandPollAtMs_          = 0;
  uint32_t                    lastCommandActivityAtMs_      = 0;
  uint32_t                    lastConfigPollAtMs_           = 0;
  uint32_t                    lastWeatherPollAtMs_          = 0;
  uint32_t                    lastHistoryServiceAtMs_       = 0;

  HourlySensorAccumulator     hourAcc_;
  HourlySensorAccumulator     segAcc_;
  MinuteSensorAccumulator     minuteAcc_;
  MinuteSensorAccumulator     completedMinuteAcc_;
  char                        activeHistDateKey_[12]        = {0};
  char                        activeMinuteDateKey_[12]      = {0};
  char                        completedMinuteDateKey_[12]   = {0};
  uint8_t                     activeHistHour_               = 255;
  uint16_t                    activeMinuteOfDay_            = 65535;
  uint8_t                     activeSegIdx_                 = 0;
  uint8_t                     activeHourGapCount_           = 0;
  bool                        activeHistValid_              = false;
  bool                        activeHistDirty_              = false;
  bool                        activeMinuteValid_            = false;
  bool                        activeMinuteDirty_            = false;
  bool                        completedMinutePending_       = false;
  bool                        pendingHourFlush_             = false;
  char                        pendingHourDateKey_[12]       = {0};
  uint8_t                     pendingHourVal_               = 0;
  uint8_t                     pendingHourSegIdx_            = 0;
  uint8_t                     pendingHourGapCount_          = 0;
  HourlySensorAccumulator     pendingHourAcc_;
  HourlySensorAccumulator     pendingHourSegAcc_;
  bool                        activeSegNeedsImmediateFlush_ = false;
  bool                        cloudHourInspectedForBoot_    = false;
  uint32_t                    lastHistoryFlushAtMs_         = 0;
  char                        lastPrunedDateKey_[12]        = {0};
  uint32_t                    lastPruneAttemptAtMs_         = 0;

  WiFiClientSecure            rtdbClient_;
  HTTPClient                  rtdbHttp_;
  bool                        rtdbHttpActive_               = false;
  uint32_t                    lastRtdbActivityAtMs_         = 0;
  uint8_t                     consecutiveTransportFailures_ = 0;
  uint32_t                    firstTransportFailureAtMs_    = 0;
};
