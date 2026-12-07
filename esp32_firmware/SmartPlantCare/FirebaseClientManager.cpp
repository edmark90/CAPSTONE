/**
 * @file FirebaseClientManager.cpp
 * @brief Core 0 FreeRTOS Network Worker implementation: non-blocking Wi-Fi reconnect
 *        with async channel scanning & progressive backoff, NTP, Firebase RTDB REST sync,
 *        URL secret redaction, strict pulseMs validation, and Open-Meteo 3h weather fetcher.
 */

#include "FirebaseClientManager.h"
#include "RootCaBundle.h"
#include "JsonNumber.h"
#include <esp_wifi.h>
#include <math.h>
#include <string.h>
#include <sys/time.h>
#include <time.h>

namespace {
constexpr uint32_t ID_TOKEN_REFRESH_INTERVAL_MS   = 3000000UL;  // Refresh at 50 min
constexpr uint32_t AUTH_RETRY_BACKOFF_MS          = 5000UL;     // Fast 5s retry on transient auth hiccup
constexpr uint32_t DIRECT_WEATHER_FETCH_PERIOD_MS = 900000UL;   // Every 15 min
constexpr uint32_t DIRECT_WEATHER_RETRY_MS        = 30000UL;    // Retry failed weather fetch after 30s
constexpr uint32_t WORKER_STACK_BYTES             = 14336UL;    // Dedicated 14 KB stack for TLS + JSON on Core 0

void redactQueryParamInPlace(String& s, const char* paramPrefix) {
  int idx = s.indexOf(paramPrefix);
  while (idx >= 0) {
    const int valStart = idx + static_cast<int>(strlen(paramPrefix));
    int valEnd = s.indexOf('&', valStart);
    if (valEnd < 0) {
      s = s.substring(0, valStart) + "<redacted>";
      return;
    }
    s = s.substring(0, valStart) + "<redacted>" + s.substring(valEnd);
    idx = s.indexOf(paramPrefix, valStart + 10);
  }
}
}  // namespace

String FirebaseClientManager::redactUrlForLog(const String& url) {
  String clean = url;
  redactQueryParamInPlace(clean, "?auth=");
  redactQueryParamInPlace(clean, "&auth=");
  redactQueryParamInPlace(clean, "?key=");
  redactQueryParamInPlace(clean, "&key=");
  return clean;
}

void FirebaseClientManager::begin(ProvisioningPairingManager* provisioning) {
  provisioning_ = provisioning;
  if (!mailboxMutex_) {
    mailboxMutex_ = xSemaphoreCreateMutex();
  }
  rtdbClient_.setCACert(kSmartPlantCareRootCaPem);
  if (!provisioning_ || !provisioning_->isSetupApActive()) {
    WiFi.mode(WIFI_STA);
  }
  WiFi.setAutoReconnect(false);
}

void FirebaseClientManager::startBackgroundWorkerTask() {
  if (workerTaskHandle_ != nullptr) {
    return;
  }
  BaseType_t created = xTaskCreatePinnedToCore(
      &FirebaseClientManager::workerTaskTrampoline,
      "spc_net_worker",
      WORKER_STACK_BYTES,
      this,
      1,
      &workerTaskHandle_,
      0);  // Pinned to Core 0 (PRO_CPU); Core 1 (APP_CPU) runs deterministic irrigation loop()
  if (created == pdPASS) {
    Serial.println(F("[NET] Core 0 isolated network worker task started (zero Core 1 irrigation blocking)."));
  } else {
    Serial.println(F("[NET] ERROR: Failed to start Core 0 network worker task!"));
  }
}

void FirebaseClientManager::workerTaskTrampoline(void* arg) {
  auto* self = static_cast<FirebaseClientManager*>(arg);
  if (self) {
    self->workerLoop();
  }
  vTaskDelete(nullptr);
}

uint64_t FirebaseClientManager::currentEpochMs() const {
  struct timeval wallTime;
  gettimeofday(&wallTime, nullptr);
  if (wallTime.tv_sec > 1700000000L) {
    return static_cast<uint64_t>(wallTime.tv_sec) * 1000ULL + wallTime.tv_usec / 1000ULL;
  }
  return static_cast<uint64_t>(millis());
}

String FirebaseClientManager::buildRtdbUrl(const String& path) const {
  String url = String(Secrets::FIREBASE_RTDB_BASE_URL) + path;
  if (idTokenValid_ && idToken_.length() > 0) {
    url += (path.indexOf('?') >= 0 ? "&auth=" : "?auth=") + idToken_;
  }
  return url;
}

// ============================================================================
// CORE 1 <-> CORE 0 NON-BLOCKING MAILBOX METHODS
// ============================================================================

void FirebaseClientManager::pushCore1Snapshot(const Core1ToCore0Snapshot& snap,
                                              bool forceImmediateTelemetry) {
  if (!mailboxMutex_) return;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    latestSnap_ = snap;
    if (forceImmediateTelemetry) {
      forceTelemetryFlag_ = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
}

void FirebaseClientManager::stageOutboundQueues(EventNotificationManager& events,
                                                IrrigationController& irrigation,
                                                DiagnosticsMetrics& ioDiag) {
  if (!mailboxMutex_) return;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) != pdTRUE) {
    return;
  }

  // 1. Sync Core 0 counters into Core 1 diagnostics
  if (syncSuccessDelta_ > 0) {
    ioDiag.firebaseSyncSuccessCnt += syncSuccessDelta_;
    syncSuccessDelta_ = 0;
  }
  if (syncFailDelta_ > 0) {
    ioDiag.firebaseSyncFailCnt += syncFailDelta_;
    syncFailDelta_ = 0;
  }
  ioDiag.wifiReconnectCount = wifiReconnectCountShared_;
  ioDiag.wifiRssiDbm        = wifiRssiShared_;

  // 2. Harvest completed Core 0 flushes and advance Core 1 queues safely
  if (stagedReportStatus_ == StagedStatus::SENT_OK ||
      stagedReportStatus_ == StagedStatus::FAILED_PERMANENT) {
    CommandExecutionReport headRep;
    if (irrigation.peekPendingCommandReport(headRep) &&
        strcmp(headRep.commandId, stagedReport_.commandId) == 0 &&
        strcmp(headRep.state, stagedReport_.state) == 0) {
      irrigation.popOldestCommandReport();
    }
    stagedReportStatus_ = StagedStatus::EMPTY;
  } else if (stagedReportStatus_ == StagedStatus::FAILED_TRANSIENT) {
    stagedReportStatus_ = StagedStatus::EMPTY;  // Keep in irrigation queue to retry
  }

  if (stagedEventStatus_ == StagedStatus::SENT_OK ||
      stagedEventStatus_ == StagedStatus::FAILED_PERMANENT) {
    DeviceEventRecord headEv;
    if (events.peekNextPending(headEv) &&
        strcmp(headEv.eventId, stagedEvent_.eventId) == 0) {
      events.popOldestPending();
    }
    stagedEventStatus_ = StagedStatus::EMPTY;
  } else if (stagedEventStatus_ == StagedStatus::FAILED_TRANSIENT) {
    stagedEventStatus_ = StagedStatus::EMPTY;  // Keep in events queue (still purgeable offline!)
  }

  if (stagedHistoryStatus_ == StagedStatus::SENT_OK ||
      stagedHistoryStatus_ == StagedStatus::FAILED_PERMANENT) {
    IrrigationHistoryRecord headHist;
    if (irrigation.peekPendingIrrigationHistory(headHist) &&
        headHist.startedAtUptimeMs == stagedHistory_.startedAtUptimeMs &&
        strcmp(headHist.crop, stagedHistory_.crop) == 0) {
      irrigation.popOldestIrrigationHistory();
    }
    stagedHistoryStatus_ = StagedStatus::EMPTY;
  } else if (stagedHistoryStatus_ == StagedStatus::FAILED_TRANSIENT) {
    stagedHistoryStatus_ = StagedStatus::EMPTY;
  }

  // 3. Stage next outbound items ONLY when cloud is online, authenticated, AND /meta has been
  //    verified this boot (preventing stale-epoch event drops right after offline unclaim/reclaim!)
  const bool cloudReady =
      wifiConnectedFlag_ && authReadyFlag_ && cloudMetaVerifiedThisBoot_ &&
      (latestSnap_.ownershipState == OwnershipState::OWNED) &&
      !latestSnap_.portalOrWifiTestBusy;

  if (cloudReady) {
    if (stagedReportStatus_ == StagedStatus::EMPTY) {
      CommandExecutionReport nextRep;
      if (irrigation.peekPendingCommandReport(nextRep) && nextRep.hasReport) {
        stagedReport_       = nextRep;
        stagedReportStatus_ = StagedStatus::READY_FOR_CORE0;
      }
    }
    if (stagedEventStatus_ == StagedStatus::EMPTY) {
      DeviceEventRecord nextEv;
      if (events.peekNextPending(nextEv)) {
        stagedEvent_       = nextEv;
        stagedEventStatus_ = StagedStatus::READY_FOR_CORE0;
      }
    }
    if (stagedHistoryStatus_ == StagedStatus::EMPTY &&
        !latestSnap_.actuatorBusy &&
        currentEpochMs() > 1700000000000ULL) {
      IrrigationHistoryRecord nextHist;
      if (irrigation.peekPendingIrrigationHistory(nextHist)) {
        stagedHistory_       = nextHist;
        stagedHistoryStatus_ = StagedStatus::READY_FOR_CORE0;
      }
    }
  }

  xSemaphoreGive(mailboxMutex_);
}

bool FirebaseClientManager::popInboundCommand(CommandRequest& outCmd) {
  if (!mailboxMutex_) return false;
  bool got = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    if (inboundCount_ > 0) {
      outCmd        = inboundCmds_[inboundHead_];
      inboundHead_  = (inboundHead_ + 1) % Config::INBOUND_CMD_QUEUE_CAPACITY;
      inboundCount_--;
      got = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return got;
}

bool FirebaseClientManager::enqueueInboundCommandFromCore0(const CommandRequest& cmd) {
  if (!mailboxMutex_) return false;
  bool queued = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
    // Prevent duplicate commandId already sitting in inboundCmds_
    bool alreadyQueued = false;
    for (size_t i = 0; i < inboundCount_; ++i) {
      const size_t idx = (inboundHead_ + i) % Config::INBOUND_CMD_QUEUE_CAPACITY;
      if (strcmp(inboundCmds_[idx].commandId, cmd.commandId) == 0) {
        alreadyQueued = true;
        break;
      }
    }
    if (alreadyQueued) {
      queued = true;
    } else if (inboundCount_ < Config::INBOUND_CMD_QUEUE_CAPACITY) {
      inboundCmds_[inboundTail_] = cmd;
      inboundTail_               = (inboundTail_ + 1) % Config::INBOUND_CMD_QUEUE_CAPACITY;
      inboundCount_++;
      queued = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return queued;
}

bool FirebaseClientManager::popCloudMetaUpdate(CloudMetaUpdate& outMeta) {
  if (!mailboxMutex_) return false;
  bool got = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    if (pendingMetaUpdate_.pending) {
      outMeta                    = pendingMetaUpdate_;
      pendingMetaUpdate_.pending = false;
      got                        = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return got;
}

bool FirebaseClientManager::popCloudConfigUpdate(CloudConfigUpdate& outCfg) {
  if (!mailboxMutex_) return false;
  bool got = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    if (pendingConfigUpdate_.pending) {
      outCfg                       = pendingConfigUpdate_;
      pendingConfigUpdate_.pending = false;
      got                          = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return got;
}

bool FirebaseClientManager::popCloudWeatherUpdate(CloudWeatherUpdate& outWeather) {
  if (!mailboxMutex_) return false;
  bool got = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    if (pendingWeatherUpdate_.pending) {
      outWeather                    = pendingWeatherUpdate_;
      pendingWeatherUpdate_.pending = false;
      got                           = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return got;
}

bool FirebaseClientManager::consumeWifiConnectedBeep() {
  if (!mailboxMutex_) return false;
  bool val = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    val                       = wifiConnectedBeepPending_;
    wifiConnectedBeepPending_ = false;
    xSemaphoreGive(mailboxMutex_);
  }
  return val;
}

bool FirebaseClientManager::consumeWifiVerifiedMarkerSent() {
  if (!mailboxMutex_) return false;
  bool val = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    val                          = wifiVerifiedMarkerSentEvent_;
    wifiVerifiedMarkerSentEvent_ = false;
    xSemaphoreGive(mailboxMutex_);
  }
  return val;
}

bool FirebaseClientManager::consumeResetAckCompleted() {
  if (!mailboxMutex_) return false;
  bool val = false;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    val                     = resetAckCompletedEvent_;
    resetAckCompletedEvent_ = false;
    xSemaphoreGive(mailboxMutex_);
  }
  return val;
}

void FirebaseClientManager::requestBuzzerMuteSync(bool muted) {
  if (!mailboxMutex_) return;
  if (xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    pendingBuzzerMuteSync_  = true;
    pendingBuzzerMuteValue_ = muted;
    xSemaphoreGive(mailboxMutex_);
  }
}

// ============================================================================
// CORE 0 BACKGROUND WORKER LOOP
// ============================================================================

void FirebaseClientManager::workerLoop() {
  for (;;) {
    Core1ToCore0Snapshot snap;
    bool forceTelemetry = false;
    bool hasStagedReport = false;
    bool hasStagedEvent = false;
    bool hasStagedHistory = false;

    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
      snap            = latestSnap_;
      forceTelemetry  = forceTelemetryFlag_;
      hasStagedReport = (stagedReportStatus_ == StagedStatus::READY_FOR_CORE0);
      hasStagedEvent  = (stagedEventStatus_ == StagedStatus::READY_FOR_CORE0);
      hasStagedHistory = (stagedHistoryStatus_ == StagedStatus::READY_FOR_CORE0);
      xSemaphoreGive(mailboxMutex_);
    }

    if (!snap.initialized) {
      vTaskDelay(pdMS_TO_TICKS(50));
      continue;
    }

    // Yield completely whenever Owner Setup SoftAP or live Wi-Fi password test is active on Core 1
    if (snap.portalOrWifiTestBusy) {
      abortAsyncScanIfActive();
      resetRtdbConnection();
      commandStream_.stop();
      wifiConnectedFlag_ = (WiFi.status() == WL_CONNECTED && WiFi.localIP()[0] != 0);
      vTaskDelay(pdMS_TO_TICKS(80));
      continue;
    }

    const uint32_t nowMs = millis();
    serviceNetworkAndTimeCore0(nowMs, snap);

    if (!wifiConnectedFlag_) {
      commandStream_.stop();
      vTaskDelay(pdMS_TO_TICKS(50));
      continue;
    }

    if (!ensureValidAuth(nowMs, snap)) {
      vTaskDelay(pdMS_TO_TICKS(50));
      continue;
    }

    const bool isOwnedNow = (snap.ownershipState == OwnershipState::OWNED);
    const bool urgentMeta =
        (!isOwnedNow) || (!cloudMetaVerifiedThisBoot_) || urgentMetaCheck_ || snap.resetAckPendingToCloud;
    const uint32_t metaIntervalMs = urgentMeta ? 1800UL : Config::INTERVAL_META_POLL_MS;

    // 1. Urgent /meta sync (boot check, CLAIM_PENDING, RESET_PENDING, or post-401/403)
    if (urgentMeta && (lastMetaPollAtMs_ == 0 || uint32_t(nowMs - lastMetaPollAtMs_) >= metaIntervalMs)) {
      lastMetaPollAtMs_ = nowMs;
      urgentMetaCheck_  = false;
      syncMetaNodeCore0(nowMs, snap);
      if (snap.resetAckPendingToCloud) {
        if (sendResetAckToBackend(nowMs, snap)) {
          resetRtdbConnection();
          if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
            resetAckCompletedEvent_ = true;
            xSemaphoreGive(mailboxMutex_);
          }
        }
      }
      vTaskDelay(pdMS_TO_TICKS(15));
      continue;
    }

    if (!isOwnedNow) {
      commandStream_.stop();
      vTaskDelay(pdMS_TO_TICKS(50));
      continue;
    }

    // 2. Flush ordered hardware command reports before nonessential network work.
    if (hasStagedReport) {
      flushStagedCommandReportCore0(millis(), snap);
    }

    // Dedicated SSE socket receives commands without polling or request-state writes.
    commandStream_.service(buildRtdbUrl("/devices/" + String(snap.deviceId) + "/commandRequests.json"),
                           this, &FirebaseClientManager::receiveCommandStreamEvent);
    const bool shouldReadCommandInbox = commandStream_.connected() ? commandInboxDirty_ :
        (lastCommandPollAtMs_ == 0 || uint32_t(millis() - lastCommandPollAtMs_) >= Config::INTERVAL_COMMAND_POLL_MS);
    if (shouldReadCommandInbox) {
      lastCommandPollAtMs_ = millis();
      if (syncPendingCommandsCore0(lastCommandPollAtMs_, snap) > 0) {
        lastCommandActivityAtMs_ = millis();
        // Let Core 1 stage execution evidence before other network work.
        vTaskDelay(pdMS_TO_TICKS(1));
        continue;
      }
    }
    if (hasStagedReport) {
      // Acknowledge the sent mailbox before staging the next ordered transition.
      vTaskDelay(pdMS_TO_TICKS(1));
      continue;
    }

    // 4. Flush pending DeviceEventRecord & BuzzerMute config (after command reports & polls)
    if (hasStagedEvent) {
      flushStagedEventCore0(millis(), snap);
    }
    bool syncMuteNow = false;
    bool muteTargetVal = false;
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
      if (pendingBuzzerMuteSync_) {
        syncMuteNow   = true;
        muteTargetVal = pendingBuzzerMuteValue_;
      }
      xSemaphoreGive(mailboxMutex_);
    }
    if (syncMuteNow) {
      String muteUrl = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/config/buzzerMuted.json?print=silent");
      String muteResp;
      if (httpRequestJson("PUT", muteUrl, muteTargetVal ? "true" : "false", muteResp, snap.actuatorBusy)) {
        if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
          if (pendingBuzzerMuteValue_ == muteTargetVal) {
            pendingBuzzerMuteSync_ = false;
          }
          xSemaphoreGive(mailboxMutex_);
        }
      }
    }

    // 5. Live /status & /telemetry snapshot (immediate on state transitions, 2.5s watering, 4.0s idle)
    const uint32_t telIntervalMs =
        (lastSuccessfulSyncMs_ == 0) ? 2500UL
        : (snap.actuatorBusy ? 2500UL : Config::INTERVAL_TELEMETRY_MS);
    if (forceTelemetry || lastTelemetryAtMs_ == 0 || uint32_t(millis() - lastTelemetryAtMs_) >= telIntervalMs) {
      if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
        forceTelemetryFlag_ = false;
        snap = latestSnap_;  // Refresh latest snapshot right before publishing
        xSemaphoreGive(mailboxMutex_);
      }
      const uint32_t pubNow = millis();
      lastTelemetryAtMs_ = pubNow;
      if (publishStatusAndTelemetryCore0(pubNow, snap)) {
        recordLiveSampleForHistoryCore0(pubNow, snap);
      }
    }

    // Defer non-urgent background polls while actuator is busy, a command report is pending,
    // or a command was just handled (<8s ago) so the RTDB Keep-Alive socket stays hot!
    const bool recentCommandBurst =
        (lastCommandActivityAtMs_ != 0) &&
        (uint32_t(millis() - lastCommandActivityAtMs_) < 8000UL);
    if (!snap.actuatorBusy && !hasStagedReport && !recentCommandBurst && cloudMetaVerifiedThisBoot_) {
      const uint32_t bgNow = millis();
      if (uint32_t(bgNow - lastMetaPollAtMs_) >= Config::INTERVAL_META_POLL_MS) {
        lastMetaPollAtMs_ = bgNow;
        syncMetaNodeCore0(bgNow, snap);
      } else if (hasStagedHistory ||
                 uint32_t(bgNow - lastHistoryServiceAtMs_) >= Config::INTERVAL_HISTORY_SERVICE_MS) {
        lastHistoryServiceAtMs_ = bgNow;
        serviceHistorySyncAndRetentionCore0(bgNow, snap);
      } else if (lastConfigPollAtMs_ == 0 ||
                 uint32_t(bgNow - lastConfigPollAtMs_) >= Config::INTERVAL_CONFIG_POLL_MS) {
        lastConfigPollAtMs_ = bgNow;
        syncConfigNodeCore0(snap);
      } else if (weatherRefreshRequested_ ||
                 (!snap.weather.valid && uint32_t(bgNow - lastWeatherPollAtMs_) >= 5000UL) ||
                 lastWeatherPollAtMs_ == 0 ||
                 uint32_t(bgNow - lastWeatherPollAtMs_) >= Config::INTERVAL_WEATHER_POLL_MS) {
        weatherRefreshRequested_ = false;
        lastWeatherPollAtMs_     = bgNow;
        syncWeatherNodeCore0(bgNow, snap);
      }
    }

    vTaskDelay(pdMS_TO_TICKS(25));
  }
}

// ============================================================================
// NON-BLOCKING WI-FI RECONNECTION WITH ASYNC SCAN & PROGRESSIVE BACKOFF
// ============================================================================

void FirebaseClientManager::abortAsyncScanIfActive() {
  if (wifiAsyncScanActive_) {
    WiFi.scanDelete();
    wifiAsyncScanActive_ = false;
  }
}

void FirebaseClientManager::serviceNetworkAndTimeCore0(uint32_t nowMs,
                                                       const Core1ToCore0Snapshot& snap) {
  if (!snap.hasWifiCredentials || snap.wifiSsid[0] == '\0') {
    wifiConnectedFlag_ = false;
    return;
  }

  if (WiFi.status() == WL_CONNECTED && WiFi.localIP()[0] != 0) {
    abortAsyncScanIfActive();
    wifiConnectedFlag_     = true;
    wifiAttemptActive_     = false;
    wifiConnectAttemptNum_ = 0;
    wifiDhcpWaitStartMs_   = 0;
    wifiBackoffMs_         = Config::WIFI_RECONNECT_MIN_MS;  // Reset progressive backoff on success!

    const int8_t rssi = static_cast<int8_t>(WiFi.RSSI());
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
      wifiRssiShared_ = rssi;
      xSemaphoreGive(mailboxMutex_);
    }

    // Self-heal zombie Wi-Fi sessions (router dropped ARP/NAT while ESP32 still reports WL_CONNECTED)
    if (consecutiveTransportFailures_ >= 6 &&
        firstTransportFailureAtMs_ != 0 &&
        uint32_t(nowMs - firstTransportFailureAtMs_) >= 25000UL) {
      Serial.printf("[NET] Zombie Wi-Fi detected (%u consecutive HTTPS failures over %lu ms) — recycling STA link...\n",
                    static_cast<unsigned int>(consecutiveTransportFailures_),
                    static_cast<unsigned long>(uint32_t(nowMs - firstTransportFailureAtMs_)));
      consecutiveTransportFailures_ = 0;
      firstTransportFailureAtMs_    = 0;
      wifiConnectedAtMs_            = 0;
      wifiConnectedFlag_            = false;
      lastWifiAttemptAtMs_          = 0;
      resetRtdbConnection();
      esp_wifi_disconnect();
      return;
    }

    if (wifiConnectedAtMs_ == 0) {
      wifiConnectedAtMs_ = (nowMs == 0) ? 1UL : nowMs;
      WiFi.setTxPower(WIFI_POWER_17dBm);
      WiFi.setAutoReconnect(true);
      Serial.printf("[NET] Wi-Fi connected (IP=%s, ch=%ld, RSSI=%d dBm). Settling network stack...\n",
                    WiFi.localIP().toString().c_str(),
                    static_cast<long>(WiFi.channel()),
                    static_cast<int>(rssi));
      const bool justBeepedForPairing =
          (snap.lastPairedAtMs > 0) && (uint32_t(nowMs - snap.lastPairedAtMs) < 12000UL);
      if (!justBeepedForPairing && mailboxMutex_ &&
          xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
        wifiConnectedBeepPending_ = true;
        xSemaphoreGive(mailboxMutex_);
      }
    }

    if (!ntpConfigured_ && (nowMs - wifiConnectedAtMs_ >= 2000UL)) {
      configTime(0, 0, "216.239.35.0", "129.6.15.28");
      ntpConfigured_ = true;
      Serial.println(F("[NET] NTP sync started."));
    }
    return;
  }

  wifiConnectedFlag_ = false;

  // Give DHCP up to 12s if STA already associated with AP
  if (WiFi.status() == WL_CONNECTED && WiFi.localIP()[0] == 0) {
    if (wifiDhcpWaitStartMs_ == 0) {
      wifiDhcpWaitStartMs_ = (nowMs == 0) ? 1UL : nowMs;
      Serial.println(F("[NET] Wi-Fi associated — waiting for router DHCP IP..."));
    }
    if (uint32_t(nowMs - wifiDhcpWaitStartMs_) < 12000UL) {
      return;
    }
    Serial.println(F("[NET] DHCP wait timed out (12s); retrying Wi-Fi connection..."));
    wifiDhcpWaitStartMs_ = 0;
  } else {
    wifiDhcpWaitStartMs_ = 0;
  }

  wifiConnectedAtMs_ = 0;
  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    wifiRssiShared_ = -127;
    xSemaphoreGive(mailboxMutex_);
  }
  resetRtdbConnection();

  // Handle completion of non-blocking async scan for Profile 2
  if (wifiAsyncScanActive_) {
    const int scanRes = WiFi.scanComplete();
    if (scanRes == WIFI_SCAN_RUNNING && uint32_t(nowMs - wifiAsyncScanStartedMs_) < 6000UL) {
      return;  // Still scanning asynchronously without blocking!
    }
    wifiAsyncScanActive_ = false;
    const bool hasPass = (strlen(snap.wifiPassword) > 0);
    int32_t targetCh = 0;
    uint8_t targetBssid[6] = {0};
    bool    foundTarget = false;
    int     bestRssi = -1000;
    if (scanRes > 0) {
      for (int i = 0; i < scanRes; ++i) {
        if (WiFi.SSID(i) == snap.wifiSsid && WiFi.RSSI(i) > bestRssi) {
          bestRssi = WiFi.RSSI(i);
          targetCh = WiFi.channel(i);
          const uint8_t* b = WiFi.BSSID(i);
          if (b) {
            memcpy(targetBssid, b, 6);
            foundTarget = true;
          }
        }
      }
    }
    WiFi.scanDelete();
    WiFi.setTxPower(WIFI_POWER_17dBm);
    if (foundTarget && targetCh >= 1 && targetCh <= 13) {
      Serial.printf("[NET] Async scan locked '%s' ch=%ld rssi=%d dBm\n",
                    snap.wifiSsid, static_cast<long>(targetCh), bestRssi);
      WiFi.begin(snap.wifiSsid, hasPass ? snap.wifiPassword : nullptr, targetCh, targetBssid, true);
    } else if (hasPass) {
      WiFi.begin(snap.wifiSsid, snap.wifiPassword);
    } else {
      WiFi.begin(snap.wifiSsid);
    }
    return;
  }

  // Connect immediately on boot (lastWifiAttemptAtMs_ == 0), then progressive backoff 5s -> 10s -> 20s -> 40s -> 60s
  if (lastWifiAttemptAtMs_ == 0 || uint32_t(nowMs - lastWifiAttemptAtMs_) >= wifiBackoffMs_) {
    const bool isInitialAttempt = (lastWifiAttemptAtMs_ == 0);
    lastWifiAttemptAtMs_ = (nowMs == 0) ? 1UL : nowMs;
    wifiAttemptActive_   = true;

    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
      wifiReconnectCountShared_++;
      xSemaphoreGive(mailboxMutex_);
    }

    const uint8_t profileIdx = wifiConnectAttemptNum_ % 3;
    wifiConnectAttemptNum_++;

    // Update progressive backoff for subsequent retry
    if (isInitialAttempt) {
      wifiBackoffMs_ = Config::WIFI_RECONNECT_MIN_MS;
    } else {
      const uint32_t doubled = wifiBackoffMs_ * 2UL;
      wifiBackoffMs_ = (doubled > Config::WIFI_RECONNECT_MAX_MS)
                           ? Config::WIFI_RECONNECT_MAX_MS
                           : doubled;
    }

    Serial.printf("[NET] Connecting to Wi-Fi SSID '%s' (attempt #%u, profile=%u, nextBackoff=%lu ms)...\n",
                  snap.wifiSsid,
                  static_cast<unsigned int>(wifiConnectAttemptNum_),
                  static_cast<unsigned int>(profileIdx),
                  static_cast<unsigned long>(wifiBackoffMs_));

    const bool hasPass = (strlen(snap.wifiPassword) > 0);
    WiFi.persistent(false);
    WiFi.setAutoReconnect(false);
    if (WiFi.getMode() != WIFI_STA) {
      WiFi.mode(WIFI_STA);
      vTaskDelay(pdMS_TO_TICKS(40));
    }
    esp_wifi_disconnect();
    vTaskDelay(pdMS_TO_TICKS(40));

    wifi_country_t country;
    memset(&country, 0, sizeof(country));
    country.cc[0]  = 'P';
    country.cc[1]  = 'H';
    country.schan  = 1;
    country.nchan  = 13;
    country.policy = WIFI_COUNTRY_POLICY_AUTO;
    esp_wifi_set_country(&country);

    WiFi.setSleep(false);
    const wifi_auth_mode_t minAuth = hasPass ? WIFI_AUTH_WEP : WIFI_AUTH_OPEN;
    WiFi.setScanMethod(WIFI_ALL_CHANNEL_SCAN);
    WiFi.setSortMethod(WIFI_CONNECT_AP_BY_SIGNAL);
    WiFi.setMinSecurity(minAuth);

    if (profileIdx == 0) {
      WiFi.setTxPower(WIFI_POWER_17dBm);
      if (hasPass) {
        WiFi.begin(snap.wifiSsid, snap.wifiPassword);
      } else {
        WiFi.begin(snap.wifiSsid);
      }
    } else if (profileIdx == 1) {
      esp_wifi_set_bandwidth(WIFI_IF_STA, WIFI_BW_HT20);
      WiFi.setTxPower(WIFI_POWER_15dBm);
      const char* passArg = hasPass ? snap.wifiPassword : static_cast<const char*>(nullptr);
      WiFi.begin(snap.wifiSsid, passArg, static_cast<int32_t>(0), static_cast<const uint8_t*>(nullptr), false);

      wifi_config_t conf;
      memset(&conf, 0, sizeof(conf));
      if (esp_wifi_get_config(WIFI_IF_STA, &conf) == ESP_OK) {
        conf.sta.scan_method        = WIFI_ALL_CHANNEL_SCAN;
        conf.sta.sort_method        = WIFI_CONNECT_AP_BY_SIGNAL;
        conf.sta.channel            = 0;
        conf.sta.bssid_set          = 0;
        conf.sta.threshold.rssi     = -127;
        conf.sta.threshold.authmode = minAuth;
        conf.sta.pmf_cfg.capable    = false;
        conf.sta.pmf_cfg.required   = false;
        if (esp_wifi_set_config(WIFI_IF_STA, &conf) == ESP_ERR_WIFI_STATE) {
          esp_wifi_disconnect();
          vTaskDelay(pdMS_TO_TICKS(60));
          esp_wifi_set_config(WIFI_IF_STA, &conf);
        }
      }
      if (WiFi.begin() == WL_CONNECT_FAILED) {
        esp_wifi_connect();
      }
    } else {
      // Profile 2: Non-blocking async 2.4 GHz scan!
      WiFi.scanDelete();
      int started = WiFi.scanNetworks(true, false);
      if (started == WIFI_SCAN_RUNNING || started >= 0) {
        wifiAsyncScanActive_    = true;
        wifiAsyncScanStartedMs_ = nowMs;
      } else if (hasPass) {
        WiFi.begin(snap.wifiSsid, snap.wifiPassword);
      } else {
        WiFi.begin(snap.wifiSsid);
      }
    }
  }
}

// ============================================================================
// FIREBASE AUTHENTICATION (BLAZE CUSTOM TOKEN + SPARK SCOPED IDENTITY)
// ============================================================================

bool FirebaseClientManager::ensureValidAuth(uint32_t nowMs, const Core1ToCore0Snapshot& snap) {
  if (!wifiConnectedFlag_ || !provisioning_) {
    authReadyFlag_ = false;
    return false;
  }
  if (wifiConnectedAtMs_ == 0 || uint32_t(nowMs - wifiConnectedAtMs_) < 1200UL) {
    return false;
  }
  if (strncmp(Secrets::FIREBASE_RTDB_BASE_URL, "https://YOUR_", 13) == 0) {
    authReadyFlag_ = false;
    return false;
  }

  if (idTokenValid_ &&
      uint32_t(nowMs - idTokenObtainedAtMs_) < ID_TOKEN_REFRESH_INTERVAL_MS) {
    authReadyFlag_ = true;
    return true;
  }

  if (lastAuthAttemptAtMs_ != 0 && uint32_t(nowMs - lastAuthAttemptAtMs_) < AUTH_RETRY_BACKOFF_MS) {
    authReadyFlag_ = idTokenValid_;
    return authReadyFlag_;
  }
  lastAuthAttemptAtMs_ = nowMs;

  const bool functionsConfigured =
      (strlen(Secrets::BACKEND_FUNCTIONS_BASE_URL) > 0) &&
      (strstr(Secrets::BACKEND_FUNCTIONS_BASE_URL, "YOUR_REGION") == nullptr) &&
      (strstr(Secrets::BACKEND_FUNCTIONS_BASE_URL, "YOUR_PROJECT_ID") == nullptr);

  if (functionsConfigured && requestCustomTokenAndSignIn(nowMs, snap)) {
    sparkDirectMode_ = false;
    authReadyFlag_   = true;
    return true;
  }

  const bool ok = requestAnonymousOrSparkAuth(nowMs, snap);
  authReadyFlag_ = ok;
  return ok;
}

bool FirebaseClientManager::requestCustomTokenAndSignIn(uint32_t nowMs,
                                                        const Core1ToCore0Snapshot& snap) {
  String mintUrl = String(Secrets::BACKEND_FUNCTIONS_BASE_URL) + "/mintDeviceCustomToken";
  JsonDocument reqDoc;
  reqDoc["deviceId"]         = snap.deviceId;
  reqDoc["deviceAuthSecret"] = snap.deviceAuthSecret;
  reqDoc["bootId"]           = snap.bootId;
  reqDoc["firmwareVersion"]  = Config::FIRMWARE_VERSION;

  String reqBody, mintResp;
  serializeJson(reqDoc, reqBody);
  if (!httpRequestJson("POST", mintUrl, reqBody, mintResp, snap.actuatorBusy)) {
    return false;
  }

  JsonDocument mintDoc;
  if (deserializeJson(mintDoc, mintResp) != DeserializationError::Ok) {
    return false;
  }
  const char* customToken = mintDoc["customToken"] | "";
  if (strlen(customToken) == 0) {
    return false;
  }

  String signInUrl =
      String("https://identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=") +
      Secrets::FIREBASE_WEB_API_KEY;
  JsonDocument signInReq;
  signInReq["token"]             = customToken;
  signInReq["returnSecureToken"] = true;
  String signInBody, signInResp;
  serializeJson(signInReq, signInBody);

  if (!httpRequestJson("POST", signInUrl, signInBody, signInResp, snap.actuatorBusy)) {
    return false;
  }

  JsonDocument signInDoc;
  if (deserializeJson(signInDoc, signInResp) != DeserializationError::Ok) {
    return false;
  }
  const char* tokenStr = signInDoc["idToken"] | "";
  if (strlen(tokenStr) == 0) {
    return false;
  }

  idToken_             = tokenStr;
  idTokenObtainedAtMs_ = nowMs;
  idTokenValid_        = true;
  Serial.println(F("[AUTH] Firebase Custom Token ID acquired (Blaze Mode)."));
  return true;
}

bool FirebaseClientManager::requestAnonymousOrSparkAuth(uint32_t nowMs,
                                                        const Core1ToCore0Snapshot& snap) {
  if (strncmp(Secrets::FIREBASE_WEB_API_KEY, "YOUR_", 5) != 0 && provisioning_) {
    char savedRefreshToken[512] = {0};
    const uint8_t savedAuthMode = provisioning_->loadSparkAuthMode();
    if (savedAuthMode == 2) {
      provisioning_->loadSparkRefreshToken(savedRefreshToken, sizeof(savedRefreshToken));
    }

    if (savedRefreshToken[0] != '\0') {
      String refreshUrl =
          String("https://securetoken.googleapis.com/v1/token?key=") +
          Secrets::FIREBASE_WEB_API_KEY;
      JsonDocument refReq;
      refReq["grant_type"]    = "refresh_token";
      refReq["refresh_token"] = savedRefreshToken;
      String refBody, refResp;
      serializeJson(refReq, refBody);
      if (httpRequestJson("POST", refreshUrl, refBody, refResp, snap.actuatorBusy)) {
        JsonDocument refDoc;
        if (deserializeJson(refDoc, refResp) == DeserializationError::Ok) {
          const char* tok     = refDoc["id_token"] | "";
          const char* nextRef = refDoc["refresh_token"] | "";
          if (strlen(tok) > 0) {
            idToken_             = tok;
            idTokenObtainedAtMs_ = nowMs;
            idTokenValid_        = true;
            sparkDirectMode_     = true;
            if (strlen(nextRef) > 0 && strcmp(nextRef, savedRefreshToken) != 0) {
              provisioning_->saveSparkRefreshToken(nextRef);
            }
            Serial.println(F("[AUTH] Renewed per-device Firebase Auth token."));
            return true;
          }
        }
      }
    }

    String devEmail = String("esp32.") + String(snap.deviceId) + "@device.smartplantcare.local";
    String devPass  = String(snap.deviceAuthSecret);
    if (devPass.length() < 6) {
      devPass = String(Secrets::DEFAULT_DEVICE_AUTH_SECRET);
    }

    JsonDocument credDoc;
    credDoc["email"]             = devEmail;
    credDoc["password"]          = devPass;
    credDoc["returnSecureToken"] = true;
    String credBody, authResp;
    serializeJson(credDoc, credBody);

    String signInUrl =
        String("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=") +
        Secrets::FIREBASE_WEB_API_KEY;
    bool signedIn = httpRequestJson("POST", signInUrl, credBody, authResp, snap.actuatorBusy);
    if (!signedIn && WiFi.status() == WL_CONNECTED) {
      String signUpDevUrl =
          String("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=") +
          Secrets::FIREBASE_WEB_API_KEY;
      signedIn = httpRequestJson("POST", signUpDevUrl, credBody, authResp, snap.actuatorBusy);
    }

    if (signedIn) {
      JsonDocument doc;
      if (deserializeJson(doc, authResp) == DeserializationError::Ok) {
        const char* tok    = doc["idToken"] | "";
        const char* refTok = doc["refreshToken"] | "";
        if (strlen(tok) > 0) {
          idToken_             = tok;
          idTokenObtainedAtMs_ = nowMs;
          idTokenValid_        = true;
          sparkDirectMode_     = true;
          if (strlen(refTok) > 0) {
            provisioning_->saveSparkRefreshToken(refTok);
            provisioning_->saveSparkAuthMode(2);
          }
          Serial.printf("[AUTH] Authenticated ESP32 device identity (%s).\n", devEmail.c_str());
          return true;
        }
      }
    }

    if (!anonAuthUnsupported_) {
      String signUpUrl =
          String("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=") +
          Secrets::FIREBASE_WEB_API_KEY;
      String resp;
      int anonHttpCode = 0;
      if (httpRequestJson("POST", signUpUrl, "{\"returnSecureToken\":true}", resp, snap.actuatorBusy, &anonHttpCode)) {
        JsonDocument doc;
        if (deserializeJson(doc, resp) == DeserializationError::Ok) {
          const char* tok    = doc["idToken"] | "";
          const char* refTok = doc["refreshToken"] | "";
          if (strlen(tok) > 0) {
            idToken_             = tok;
            idTokenObtainedAtMs_ = nowMs;
            idTokenValid_        = true;
            sparkDirectMode_     = true;
            if (strlen(refTok) > 0) {
              provisioning_->saveSparkRefreshToken(refTok);
              provisioning_->saveSparkAuthMode(1);
            }
            Serial.println(F("[AUTH] Firebase Anonymous Auth token acquired."));
            return true;
          }
        }
      } else if (anonHttpCode == 400 || anonHttpCode == 403) {
        // Only disable anonymous auth fallback on explicit server rejection (e.g. OPERATION_NOT_ALLOWED),
        // NEVER on transient network/TLS timeouts (code <= 0)!
        anonAuthUnsupported_ = true;
      }
    }
  }

  idToken_             = "";
  idTokenValid_        = false;
  sparkDirectMode_     = false;
  idTokenObtainedAtMs_ = 0;
  Serial.println(F("[AUTH] Firebase authentication failed — will retry after backoff (no unauthenticated lockout)."));
  return false;
}

// ============================================================================
// STATUS, TELEMETRY, EVENTS, COMMANDS, CONFIG, META & WEATHER SYNC (CORE 0)
// ============================================================================

bool FirebaseClientManager::publishStatusAndTelemetryCore0(
    uint32_t nowMs,
    const Core1ToCore0Snapshot& snap) {
  if (snap.ownershipState != OwnershipState::OWNED || !cloudMetaVerifiedThisBoot_) {
    return false;
  }

  JsonDocument root;
  JsonObject st = root["status"].to<JsonObject>();
  st["online"]                   = true;
  st["lastSeenAt"][".sv"]        = "timestamp";
  st["bootId"]                   = snap.bootId;
  st["commandProtocolVersion"]   = CommandProtocol::VERSION;
  st["ready"] = snap.irrState != IrrigationState::BOOT_SAFE && snap.irrState != IrrigationState::SELF_TEST &&
                !snap.faultLockout && !snap.emergencyStop && snap.reservoir.valid;
  st["firmwareVersion"]          = Config::FIRMWARE_VERSION;
  st["ipAddress"]                = WiFi.localIP().toString();
  st["wifiRssi"]                 = static_cast<int>(wifiRssiShared_);
  st["mode"]                     = (snap.cfg.mode == DeviceMode::OUTDOOR) ? "OUTDOOR" : "INDOOR";
  st["autoIrrigationEnabled"]    = snap.cfg.autoIrrigationEnabled;
  st["rainSuspensionActive"]     = snap.rain.rainSuspensionLatched;
  st["rainIntegrationState"]     = rainIntegrationStateString(snap.rain.integrationState);
  st["rainRecoveryRemainingSec"] = snap.rain.recoveryRemainingSec;
  st["weatherAdvisoryActive"]    = snap.rain.forecastAdvisoryActive;
  st["weatherUnavailableFault"]  = snap.rain.weatherUnavailableFault;
  st["reservoirSysState"]        = reservoirSysStateString(snap.reservoir.sysState);
  st["waitingForRefill"]         = snap.reservoir.waitingForRefill;
  st["emptyEpisodeId"]           = snap.reservoir.emptyEpisodeId;
  st["emergencyStop"]            = snap.emergencyStop;
  st["faultLockout"]             = snap.faultLockout;
  st["activeValve"]              = cropZoneSlug(snap.reportedZone);
  st["pumpState"]                = snap.pumpOn ? "ON" : "OFF";
  st["irrigationState"]          = irrigationStateString(snap.irrState);
  st["activePumpElapsedSec"]     = snap.activePumpElapsedSec;
  st["activePumpRemainingSec"]   = snap.activePumpRemainingSec;
  st["activeTargetDurationSec"]  = snap.activeTargetDurationSec;
  st["activeRunIsManual"]        = snap.activeRunIsManual;
  st["activeCommandId"]          = snap.activeCommandId;
  st["lastAbortReason"]          = snap.lastAbortReason;
  st["lastResetReason"]          = snap.diag.resetReasonStr;
  st["bootInterruptedWatering"]  = snap.diag.bootInterruptedWatering;
  st["physicalLoadsEnabled"]     = snap.physicalLoadsEnabled;
  st["lcdAddress"]               = snap.lcdAddr;
  st["freeHeap"]                 = snap.diag.freeHeapBytes;
  st["ownershipEpoch"]           = snap.ownershipEpoch;

  JsonObject tel = root["telemetry"].to<JsonObject>();
  tel["updatedAt"][".sv"] = "timestamp";
  tel["dhtValid"]         = snap.env.dhtValid;
  if (snap.env.dhtValid) {
    setJsonDecimal(tel["temperatureC"].to<JsonVariant>(), snap.env.temperatureC, 1);
    setJsonDecimal(tel["humidityPct"].to<JsonVariant>(), snap.env.humidityRh, 1);
  } else {
    tel["temperatureC"] = nullptr;
    tel["humidityPct"]  = nullptr;
  }
  tel["tempBand"]     = envBandShort(snap.env.tempBand);
  tel["humidityBand"] = envBandShort(snap.env.humidityBand);

  tel["lightRaw"]   = snap.env.ldrRaw;
  tel["lightValid"] = snap.env.lightValid;
  if (snap.env.lightValid) {
    setJsonDecimal(tel["lightBrightnessPct"].to<JsonVariant>(), snap.env.brightnessPct, 1);
  } else {
    tel["lightBrightnessPct"] = nullptr;
  }
  tel["lightBand"] = envBandShort(snap.env.lightBand);

  tel["rainRawWet"]        = snap.rain.rawWet;
  tel["rainWetConfirmed"]  = snap.rain.wetConfirmed;
  tel["rainAccidentalWet"] = snap.rain.accidentalWet;
  tel["rainValid"]         = snap.rain.sensorValid;

  tel["reservoirValid"]    = snap.reservoir.valid;
  tel["reservoirState"]    = reservoirStateString(snap.reservoir.state);
  tel["reservoirSysState"] = reservoirSysStateString(snap.reservoir.sysState);
  if (snap.reservoir.valid) {
    setJsonDecimal(tel["reservoirAirGapInches"].to<JsonVariant>(), snap.reservoir.airGapInches, 2);
    setJsonDecimal(tel["reservoirPct"].to<JsonVariant>(), snap.reservoir.waterLevelPct, 1);
  } else {
    tel["reservoirAirGapInches"] = nullptr;
    tel["reservoirPct"]          = nullptr;
  }

  JsonObject soilObj = tel["soil"].to<JsonObject>();
  const CropZoneId zones[3] = {CropZoneId::TOMATO, CropZoneId::CHILI, CropZoneId::EGGPLANT};
  for (int i = 0; i < 3; ++i) {
    JsonObject z = soilObj[cropZoneSlug(zones[i])].to<JsonObject>();
    z["raw"]        = snap.soil[i].rawAdc;
    z["valid"]      = snap.soil[i].valid;
    z["needsWater"] = snap.soil[i].needsWater;
    if (snap.soil[i].valid) {
      setJsonDecimal(z["pct"].to<JsonVariant>(), snap.soil[i].moisturePct, 1);
    } else {
      z["pct"] = nullptr;
    }
  }

  String body;
  body.reserve(1536);
  serializeJson(root, body);

  const bool needClockBootstrap = (time(nullptr) <= 1700000000L);
  String url = buildRtdbUrl("/devices/" + String(snap.deviceId) +
                            (needClockBootstrap ? ".json" : ".json?print=silent"));
  String resp;
  if (httpRequestJson("PATCH", url, body, resp, snap.actuatorBusy)) {
    lastSuccessfulSyncMs_ = nowMs;
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
      syncSuccessDelta_++;
      xSemaphoreGive(mailboxMutex_);
    }

    if (needClockBootstrap && resp.length() > 16) {
      JsonDocument respDoc;
      if (deserializeJson(respDoc, resp) == DeserializationError::Ok) {
        uint64_t serverTs = respDoc["status"]["lastSeenAt"] | 0ULL;
        if (serverTs < 1700000000000ULL) {
          serverTs = respDoc["telemetry"]["updatedAt"] | 0ULL;
        }
        if (serverTs >= 1700000000000ULL) {
          syncClockFromServerTimestamp(serverTs);
        }
      }
    }

    if (!firstTelemetryPublished_) {
      firstTelemetryPublished_ = true;
      Serial.printf("[SYNC] Live status & telemetry synced on Core 0 (bootId=%s, epoch=%lu)!\n",
                    snap.bootId,
                    static_cast<unsigned long>(snap.ownershipEpoch));
    }
    return true;
  }

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(5)) == pdTRUE) {
    syncFailDelta_++;
    xSemaphoreGive(mailboxMutex_);
  }
  return false;
}

bool FirebaseClientManager::flushStagedCommandReportCore0(
    uint32_t nowMs,
    const Core1ToCore0Snapshot& snap) {
  CommandExecutionReport report;
  bool hasReport = false;

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
    if (stagedReportStatus_ == StagedStatus::READY_FOR_CORE0) {
      report    = stagedReport_;
      hasReport = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }

  if (!hasReport || !report.hasReport) {
    return false;
  }
  if (report.ownershipEpoch != snap.ownershipEpoch) {
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
      stagedReportStatus_ = StagedStatus::FAILED_PERMANENT;
      xSemaphoreGive(mailboxMutex_);
    }
    return false;
  }

  const uint32_t t0 = millis();
  JsonDocument doc;
  doc["commandId"]        = report.commandId;
  doc["state"]            = report.state;
  doc["reason"]           = report.reason;
  doc["updatedAt"][".sv"] = "timestamp";
  doc["ownershipEpoch"]   = report.ownershipEpoch;
  doc["bootId"]           = snap.bootId;
  doc["executionDurationMs"] = report.executionDurationMs;
  doc["deviceUptimeMs"] = report.updatedAtMs;
  JsonDocument patch;
  patch[String("commandResults/") + report.commandId] = doc;
  if (report.isTerminal()) patch[String("commandRequests/") + report.commandId] = nullptr;

  String body, resp;
  body.reserve(256);
  serializeJson(patch, body);
  String url = buildRtdbUrl("/devices/" + String(snap.deviceId) + ".json?print=silent");
  int httpCode = 0;
  const bool ok = httpRequestJson("PATCH", url, body, resp, snap.actuatorBusy, &httpCode);
  const uint32_t putLatencyMs = uint32_t(millis() - t0);
  Serial.printf("[CMD-DIAG] REPORT_PUT cmd=%s state=%s http=%d ok=%s rtt=%lu ms reason='%s'\n",
                report.commandId,
                report.state,
                httpCode,
                ok ? "YES" : "NO",
                static_cast<unsigned long>(putLatencyMs),
                report.reason);

  if (ok) {
    lastSuccessfulSyncMs_    = nowMs;
    lastCommandActivityAtMs_ = millis();
  }
  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
    if (ok) {
      stagedReportStatus_ = StagedStatus::SENT_OK;
      syncSuccessDelta_++;
    } else if (httpCode >= 400 && httpCode < 500 && httpCode != 401 && httpCode != 403 && httpCode != 429) {
      // Permanent schema/validation 4xx: drop so it cannot head-of-line block newer command results
      stagedReportStatus_ = StagedStatus::FAILED_PERMANENT;
      syncFailDelta_++;
    } else {
      stagedReportStatus_ = StagedStatus::FAILED_TRANSIENT;
      syncFailDelta_++;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  return ok;
}

void FirebaseClientManager::flushStagedEventCore0(
    uint32_t nowMs,
    const Core1ToCore0Snapshot& snap) {
  DeviceEventRecord ev;
  bool hasEvent = false;

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
    if (stagedEventStatus_ == StagedStatus::READY_FOR_CORE0) {
      ev       = stagedEvent_;
      hasEvent = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }

  if (hasEvent) {
    JsonDocument evDoc;
    evDoc["eventId"]          = ev.eventId;
    evDoc["type"]             = ev.type;
    evDoc["severity"]         = severityToString(ev.severity);
    evDoc["title"]            = ev.title;
    evDoc["message"]          = ev.message;
    evDoc["crop"]             = strlen(ev.crop) > 0 ? ev.crop : nullptr;
    evDoc["dedupeKey"]        = ev.dedupeKey;
    evDoc["createdAt"][".sv"] = "timestamp";
    evDoc["ownershipEpoch"]   = snap.ownershipEpoch;
    if (!isnan(ev.primaryValue)) {
      setJsonDecimal(evDoc["value"].to<JsonVariant>(), ev.primaryValue, 1);
    }

    String evBody, evResp;
    evBody.reserve(512);
    serializeJson(evDoc, evBody);
    String evUrl = buildRtdbUrl("/devices/" + String(snap.deviceId) +
                                "/events/" + String(ev.eventId) + ".json?print=silent");
    int httpCode = 0;
    const bool ok = httpRequestJson("PUT", evUrl, evBody, evResp, snap.actuatorBusy, &httpCode);
    if (ok) {
      lastSuccessfulSyncMs_ = nowMs;
    }
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
      if (ok) {
        stagedEventStatus_ = StagedStatus::SENT_OK;
        syncSuccessDelta_++;
      } else if (httpCode >= 400 && httpCode < 500 && httpCode != 401 && httpCode != 403 && httpCode != 429) {
        // Duplicate/schema-rejected event: drop so it never blocks later alerts
        stagedEventStatus_ = StagedStatus::FAILED_PERMANENT;
        syncFailDelta_++;
      } else {
        // Transport or auth-refresh drop: retain in Core 1 queue
        stagedEventStatus_ = StagedStatus::FAILED_TRANSIENT;
        syncFailDelta_++;
      }
      xSemaphoreGive(mailboxMutex_);
    }
  }
}

void FirebaseClientManager::syncMetaNodeCore0(uint32_t nowMs, const Core1ToCore0Snapshot& snap) {
  String url = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/meta.json");

  if (snap.wifiVerifiedMarkerPending) {
    JsonDocument verifyDoc;
    verifyDoc["deviceId"]              = snap.deviceId;
    verifyDoc["wifiVerifiedEpoch"]     = snap.ownershipEpoch;
    verifyDoc["wifiVerifiedBootId"]    = snap.bootId;
    verifyDoc["wifiVerifiedAt"][".sv"] = "timestamp";
    String verifyBody, verifyResp;
    serializeJson(verifyDoc, verifyBody);
    if (httpRequestJson("PATCH", url, verifyBody, verifyResp, snap.actuatorBusy)) {
      if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
        wifiVerifiedMarkerSentEvent_ = true;
        xSemaphoreGive(mailboxMutex_);
      }
      Serial.printf("[PROV] Published non-owning wifiVerifiedEpoch=%lu stamp to Firebase /meta.\n",
                    static_cast<unsigned long>(snap.ownershipEpoch));
    }
  }

  String resp;
  if (!httpRequestJson("GET", url, "", resp, snap.actuatorBusy)) {
    return;
  }

  String trimmed = resp;
  trimmed.trim();

  // Captive-portal safety: ONLY treat /meta as deleted when Firebase returns exact literal "null"
  // across 2 consecutive checks — NEVER when deserializeJson fails on captive-portal HTML!
  if (trimmed == "null") {
    cloudMetaVerifiedThisBoot_ = true;
    if (consecutiveNullMetaCount_ < 10) {
      consecutiveNullMetaCount_++;
    }
    if (consecutiveNullMetaCount_ >= 2 && snap.ownershipState == OwnershipState::OWNED) {
      CloudMetaUpdate upd;
      upd.pending              = true;
      upd.metaMissingConfirmed = true;
      upd.ownershipEpoch       = snap.ownershipEpoch;
      if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
        pendingMetaUpdate_ = upd;
        xSemaphoreGive(mailboxMutex_);
      }
    }
    return;
  }

  JsonDocument doc;
  if (deserializeJson(doc, trimmed) != DeserializationError::Ok || !doc.is<JsonObject>()) {
    Serial.println(F("[PROV] WARNING: Ignoring non-JSON /meta response (captive portal / proxy)."));
    return;
  }

  consecutiveNullMetaCount_  = 0;
  cloudMetaVerifiedThisBoot_ = true;

  if (!doc["location"]["lat"].isNull() && !doc["location"]["lon"].isNull()) {
    const float newLat       = doc["location"]["lat"].as<float>();
    const float newLon       = doc["location"]["lon"].as<float>();
    const char* cloudLocName = doc["location"]["name"] | "";
    const bool validCoords   = (fabsf(newLat) > 0.0001f || fabsf(newLon) > 0.0001f);
    if (validCoords) {
      const bool coordsChanged = !ownerLocationLoaded_ ||
                                 fabsf(newLat - deviceLat_) > 0.0005f ||
                                 fabsf(newLon - deviceLon_) > 0.0005f;
      deviceLat_           = newLat;
      deviceLon_           = newLon;
      ownerLocationLoaded_ = true;
      if (strlen(cloudLocName) > 0) {
        snprintf(deviceLocationName_, sizeof(deviceLocationName_), "%s", cloudLocName);
      }
      if (coordsChanged) {
        lastDirectWeatherAtMs_   = 0;
        weatherRefreshRequested_ = true;
        Serial.printf("[WEATHER] Adopted Owner GPS location: '%s' (lat=%.4f, lon=%.4f)\n",
                      deviceLocationName_[0] ? deviceLocationName_ : "Box GPS",
                      deviceLat_, deviceLon_);
      }
    }
  }

  CloudMetaUpdate upd;
  upd.pending              = true;
  upd.metaMissingConfirmed = false;
  snprintf(upd.ownershipState, sizeof(upd.ownershipState), "%s", doc["ownershipState"] | "UNCLAIMED");
  snprintf(upd.ownerUid, sizeof(upd.ownerUid), "%s", doc["ownerUid"] | "");
  upd.hasRealOwner         = (strlen(upd.ownerUid) > 0);
  upd.ownershipEpoch       = doc["ownershipEpoch"] | 0;
  upd.resetRequired        = doc["resetRequired"] | false;
  snprintf(upd.displayName, sizeof(upd.displayName), "%s", doc["displayName"] | "");

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
    pendingMetaUpdate_ = upd;
    xSemaphoreGive(mailboxMutex_);
  }
  lastSuccessfulSyncMs_ = nowMs;
}

void FirebaseClientManager::syncWeatherNodeCore0(uint32_t nowMs,
                                                 const Core1ToCore0Snapshot& snap) {
  String url = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/weather.json");
  String resp;
  bool needDirectFetch = false;

  if (httpRequestJson("GET", url, "", resp, snap.actuatorBusy)) {
    JsonDocument doc;
    if (deserializeJson(doc, resp) == DeserializationError::Ok && !doc.isNull()) {
      bool        valid      = doc["valid"] | false;
      int         probPct    = doc["rainProbabilityPct"] | -1;
      uint64_t    fetchedAt  = doc["fetchedAt"] | 0ULL;
      uint64_t    validUntil = doc["validUntil"] | 0ULL;
      const char* winLabel   = doc["windowLabel"] | "NEXT 3 H";
      const char* locName    = doc["locationName"] | "";
      const float wLat       = doc["lat"] | 0.0f;
      const float wLon       = doc["lon"] | 0.0f;

      if (!ownerLocationLoaded_ && (fabsf(wLat) > 0.0001f || fabsf(wLon) > 0.0001f)) {
        deviceLat_           = wLat;
        deviceLon_           = wLon;
        ownerLocationLoaded_ = true;
      }
      if (strlen(locName) > 0 && deviceLocationName_[0] == '\0') {
        snprintf(deviceLocationName_, sizeof(deviceLocationName_), "%s", locName);
      }

      const uint64_t nowEpoch = currentEpochMs();
      if (validUntil == 0 ||
          (nowEpoch > 1700000000000ULL && validUntil > 1700000000000ULL && nowEpoch > validUntil)) {
        valid           = false;
        needDirectFetch = true;
      }

      if (!valid || probPct < 0) {
        needDirectFetch = true;
      } else {
        if (fetchedAt != lastCloudWeatherFetched_ || !snap.weather.valid) {
          lastCloudWeatherFetched_ = fetchedAt;
          CloudWeatherUpdate wUpd;
          wUpd.pending           = true;
          wUpd.valid             = valid;
          wUpd.probabilityPct    = probPct;
          wUpd.fetchedAtEpochMs  = fetchedAt;
          wUpd.validUntilEpochMs = validUntil;
          wUpd.receivedAtMs      = nowMs;
          snprintf(wUpd.windowLabel, sizeof(wUpd.windowLabel), "%s", winLabel);
          snprintf(wUpd.locationName, sizeof(wUpd.locationName), "%s",
                   strlen(locName) > 0 ? locName : deviceLocationName_);
          if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
            pendingWeatherUpdate_ = wUpd;
            xSemaphoreGive(mailboxMutex_);
          }
        }
        // Trust valid, non-expired Firebase /weather synced by Android (Open-Meteo or MET Norway fallback)
        // so ESP32 does NOT tear down its RTDB Keep-Alive TLS socket to retry an ISP-blocked Open-Meteo host!
        const bool cloudWeatherFresh =
            (nowEpoch <= 1700000000000ULL) ||
            (fetchedAt > 1700000000000ULL && (nowEpoch - fetchedAt) < DIRECT_WEATHER_FETCH_PERIOD_MS);
        if (cloudWeatherFresh) {
          lastDirectWeatherAtMs_   = nowMs;
          weatherDirectFailStreak_ = 0;
          needDirectFetch          = false;
        } else if (lastDirectWeatherAtMs_ == 0 ||
                   uint32_t(nowMs - lastDirectWeatherAtMs_) >= DIRECT_WEATHER_FETCH_PERIOD_MS) {
          needDirectFetch = true;
        }
      }
    } else {
      needDirectFetch = true;
    }
  } else {
    needDirectFetch = true;
  }

  // Progressive backoff (60s -> 3m -> 10m -> 15m) on direct Open-Meteo failures so an unreachable
  // weather host never repeatedly tears down the Firebase RTDB Keep-Alive TLS socket every 30s!
  const uint32_t effectiveRetryBackoffMs =
      (weatherDirectFailStreak_ == 0) ? DIRECT_WEATHER_RETRY_MS
      : (weatherDirectFailStreak_ == 1) ? 60000UL
      : (weatherDirectFailStreak_ == 2) ? 180000UL
      : (weatherDirectFailStreak_ == 3) ? 600000UL
                                        : DIRECT_WEATHER_FETCH_PERIOD_MS;
  const bool retryReady = (lastDirectWeatherRetryMs_ == 0) ||
                          (uint32_t(nowMs - lastDirectWeatherRetryMs_) >= effectiveRetryBackoffMs);
  const bool periodicDue = (lastDirectWeatherAtMs_ == 0) ||
                           (uint32_t(nowMs - lastDirectWeatherAtMs_) >= DIRECT_WEATHER_FETCH_PERIOD_MS);
  if (needDirectFetch && retryReady && (periodicDue || !snap.weather.valid)) {
    lastDirectWeatherRetryMs_ = nowMs;
    if (fetchOpenMeteoDirectAndCache(nowMs, snap)) {
      lastDirectWeatherAtMs_   = nowMs;
      weatherDirectFailStreak_ = 0;
    } else if (weatherDirectFailStreak_ < 10) {
      ++weatherDirectFailStreak_;
    }
  }
}

bool FirebaseClientManager::fetchOpenMeteoDirectAndCache(uint32_t nowMs,
                                                         const Core1ToCore0Snapshot& snap) {
  String omUrl = String("https://api.open-meteo.com/v1/forecast?latitude=") +
                 String(deviceLat_, 4) + "&longitude=" + String(deviceLon_, 4) +
                 "&hourly=precipitation_probability&forecast_hours=3&timezone=auto";

  String omResp;
  if (!httpRequestJson("GET", omUrl, "", omResp, snap.actuatorBusy)) {
    Serial.println(F("[WEATHER] Direct Open-Meteo fetch failed (will retry in 30s)."));
    return false;
  }

  JsonDocument omDoc;
  if (deserializeJson(omDoc, omResp) != DeserializationError::Ok) {
    return false;
  }

  JsonArray probs = omDoc["hourly"]["precipitation_probability"].as<JsonArray>();
  if (probs.isNull() || probs.size() == 0) {
    return false;
  }

  int maxProb = 0;
  size_t count = min(static_cast<size_t>(3), probs.size());
  for (size_t i = 0; i < count; ++i) {
    int p = probs[i] | 0;
    if (p > maxProb) maxProb = p;
  }
  maxProb = constrain(maxProb, 0, 100);

  const uint64_t nowEpoch   = currentEpochMs();
  const uint64_t validUntil = nowEpoch + Config::DEFAULT_WEATHER_MAX_AGE_MS;
  const char* locStr        = (deviceLocationName_[0] != '\0') ? deviceLocationName_ : "Manila, PH";

  lastCloudWeatherFetched_ = nowEpoch;

  CloudWeatherUpdate wUpd;
  wUpd.pending           = true;
  wUpd.valid             = true;
  wUpd.probabilityPct    = maxProb;
  wUpd.fetchedAtEpochMs  = nowEpoch;
  wUpd.validUntilEpochMs = validUntil;
  wUpd.receivedAtMs      = nowMs;
  snprintf(wUpd.windowLabel, sizeof(wUpd.windowLabel), "%s", "NEXT 3 H");
  snprintf(wUpd.locationName, sizeof(wUpd.locationName), "%s", locStr);
  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
    pendingWeatherUpdate_ = wUpd;
    xSemaphoreGive(mailboxMutex_);
  }

  Serial.printf("[WEATHER] Open-Meteo (%s, %.4f, %.4f): 3h max rainProbabilityPct=%d%%\n",
                locStr, deviceLat_, deviceLon_, maxProb);

  JsonDocument cacheDoc;
  cacheDoc["provider"]           = "open-meteo-esp32";
  cacheDoc["valid"]              = true;
  cacheDoc["rainProbabilityPct"] = maxProb;
  cacheDoc["windowHours"]        = 3;
  cacheDoc["windowLabel"]        = "NEXT 3 H";
  cacheDoc["locationName"]       = locStr;
  setJsonDecimal(cacheDoc["lat"].to<JsonVariant>(), deviceLat_, 4);
  setJsonDecimal(cacheDoc["lon"].to<JsonVariant>(), deviceLon_, 4);
  cacheDoc["fetchedAt"]          = nowEpoch;
  cacheDoc["validUntil"]         = validUntil;

  String cacheBody, rtdbResp;
  serializeJson(cacheDoc, cacheBody);
  String rtdbUrl = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/weather.json");
  httpRequestJson("PUT", rtdbUrl, cacheBody, rtdbResp, snap.actuatorBusy);
  return true;
}

void FirebaseClientManager::syncConfigNodeCore0(const Core1ToCore0Snapshot& snap) {
  String url = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/config.json");
  String resp;
  if (!httpRequestJson("GET", url, "", resp, snap.actuatorBusy)) {
    return;
  }

  JsonDocument doc;
  if (deserializeJson(doc, resp) != DeserializationError::Ok || !doc.is<JsonObject>()) {
    return;
  }

  RuntimeConfig nextCfg = snap.cfg;
  const char* modeStr = doc["mode"] | "OUTDOOR";
  nextCfg.mode = (strcmp(modeStr, "INDOOR") == 0) ? DeviceMode::INDOOR : DeviceMode::OUTDOOR;
  nextCfg.autoIrrigationEnabled = doc["autoIrrigationEnabled"] | nextCfg.autoIrrigationEnabled;
  nextCfg.rainThresholdPct      = constrain(doc["rainThresholdPct"] | nextCfg.rainThresholdPct, 10, 100);
  nextCfg.rainWetIsLow          = doc["rainWetIsLow"] | nextCfg.rainWetIsLow;
  nextCfg.wetConfirmMs          = constrain(doc["wetConfirmMs"] | nextCfg.wetConfirmMs, 5000UL, 300000UL);
  nextCfg.dryRecoverMs          = constrain(doc["dryRecoverMs"] | nextCfg.dryRecoverMs, 30000UL, 3600000UL);
  nextCfg.reservoirFullGapIn    = doc["reservoirFullGapIn"] | nextCfg.reservoirFullGapIn;
  nextCfg.reservoirEmptyGapIn   = doc["reservoirEmptyGapIn"] | nextCfg.reservoirEmptyGapIn;
  nextCfg.reservoirLowPct       = doc["reservoirLowPct"] | nextCfg.reservoirLowPct;
  nextCfg.reservoirCriticalPct  = doc["reservoirCriticalPct"] | nextCfg.reservoirCriticalPct;
  nextCfg.reservoirRecoverPct   = constrain(doc["reservoirRecoverPct"] | nextCfg.reservoirRecoverPct, 15.0f, 80.0f);
  nextCfg.tempHighC             = constrain(doc["tempHighC"] | nextCfg.tempHighC, 20.0f, 50.0f);
  nextCfg.tempHighRearmC        = fmaxf(15.0f, nextCfg.tempHighC - 2.0f);
  nextCfg.humLowRh              = constrain(doc["humLowRh"] | nextCfg.humLowRh, 15.0f, 70.0f);
  nextCfg.humLowRearmRh         = fminf(90.0f, nextCfg.humLowRh + 5.0f);
  nextCfg.lightHighPct          = constrain(doc["lightHighPct"] | nextCfg.lightHighPct, 50.0f, 100.0f);
  nextCfg.lightHighRearmPct     = fmaxf(35.0f, nextCfg.lightHighPct - 7.0f);
  nextCfg.lightLowPct           = constrain(doc["lightLowPct"] | nextCfg.lightLowPct, 0.0f, 50.0f);
  nextCfg.lightLowRearmPct      = fminf(nextCfg.lightHighRearmPct - 2.0f, nextCfg.lightLowPct + 8.0f);
  nextCfg.buzzerMuted           = doc["buzzerMuted"] | nextCfg.buzzerMuted;

  const bool hasLoadsField = !doc["physicalLoadsEnabled"].isNull();
  if (hasLoadsField) {
    nextCfg.physicalLoadsEnabled = doc["physicalLoadsEnabled"].as<bool>();
  }

  JsonObject crops = doc["crops"];
  if (!crops.isNull()) {
    const char* slugs[3] = {"tomato", "chili", "eggplant"};
    for (int i = 0; i < 3; ++i) {
      JsonObject c = crops[slugs[i]];
      if (!c.isNull()) {
        nextCfg.zones[i].enabled           = c["enabled"] | nextCfg.zones[i].enabled;
        nextCfg.zones[i].dryRaw            = c["dryRaw"] | nextCfg.zones[i].dryRaw;
        nextCfg.zones[i].wetRaw            = c["wetRaw"] | nextCfg.zones[i].wetRaw;
        const float candStart              = constrain(c["startPct"] | nextCfg.zones[i].startThresholdPct, 5.0f, 85.0f);
        const float candStop               = constrain(c["stopPct"] | nextCfg.zones[i].stopThresholdPct, candStart + 5.0f, 95.0f);
        nextCfg.zones[i].startThresholdPct = candStart;
        nextCfg.zones[i].stopThresholdPct  = candStop;
        nextCfg.zones[i].maxPumpOnMs       = constrain(c["maxRuntimeMs"] | nextCfg.zones[i].maxPumpOnMs,
                                                       Config::DEFAULT_WATER_PULSE_MS,
                                                       Config::DEFAULT_MAX_ZONE_PUMP_ON_MS);
        nextCfg.zones[i].cooldownMs        = constrain(c["cooldownMs"] | nextCfg.zones[i].cooldownMs,
                                                       10000UL, 3600000UL);

        // STRICT MILLISECOND VALIDATION: NEVER interpret 1..60 as seconds!
        if (!c["pulseMs"].isNull()) {
          const int64_t rawPulse = c["pulseMs"].as<int64_t>();
          if (rawPulse >= static_cast<int64_t>(Config::MIN_VALID_PULSE_MS) &&
              rawPulse <= static_cast<int64_t>(Config::DEFAULT_MAX_ZONE_PUMP_ON_MS)) {
            nextCfg.zones[i].pulseDurationMs = static_cast<uint32_t>(rawPulse);
            if (nextCfg.zones[i].maxPumpOnMs < nextCfg.zones[i].pulseDurationMs) {
              nextCfg.zones[i].maxPumpOnMs = nextCfg.zones[i].pulseDurationMs;
            }
          } else {
            Serial.printf("[CONFIG] WARNING: Zone %s rejected invalid pulseMs=%lld (expected %lu..%lu ms; raw seconds never auto-converted). Keeping %lu ms.\n",
                          slugs[i],
                          static_cast<long long>(rawPulse),
                          static_cast<unsigned long>(Config::MIN_VALID_PULSE_MS),
                          static_cast<unsigned long>(Config::DEFAULT_MAX_ZONE_PUMP_ON_MS),
                          static_cast<unsigned long>(nextCfg.zones[i].pulseDurationMs));
          }
        }
      }
    }
  }

  CloudConfigUpdate cfgUpd;
  cfgUpd.pending               = true;
  cfgUpd.cfg                   = nextCfg;
  cfgUpd.hasPhysicalLoadsField = hasLoadsField;
  cfgUpd.physicalLoadsEnabled  = nextCfg.physicalLoadsEnabled;

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(20)) == pdTRUE) {
    pendingConfigUpdate_ = cfgUpd;
    xSemaphoreGive(mailboxMutex_);
  }
}

bool FirebaseClientManager::isCmdInSnapshotProcessed(const Core1ToCore0Snapshot& snap,
                                                     const char* cmdId) const {
  if (!cmdId || cmdId[0] == '\0') return false;
  if (strcmp(snap.activeCommandId, cmdId) == 0) return true;
  for (size_t i = 0; i < Config::PROCESSED_CMD_RING_SIZE; ++i) {
    if (snap.processedCmdIds[i][0] != '\0' &&
        strcmp(snap.processedCmdIds[i], cmdId) == 0) {
      return true;
    }
  }
  return false;
}

void FirebaseClientManager::receiveCommandStreamEvent(void* context, const String& payload, bool isPatch) {
  auto* self = static_cast<FirebaseClientManager*>(context);
  JsonDocument event;
  if (deserializeJson(event, payload) != DeserializationError::Ok) return;
  const String path = event["path"] | "/";
  JsonVariant data = event["data"];
  if (path == "/") {
    if (!isPatch) {
      self->pendingCommandInbox_.clear();
      self->pendingCommandInbox_.set(data);
    } else {
      for (JsonPair entry : data.as<JsonObject>()) {
        if (entry.value().isNull()) self->pendingCommandInbox_.remove(entry.key());
        else self->pendingCommandInbox_[entry.key()] = entry.value();
      }
    }
  } else {
    const String key = path.substring(1);
    // Commands are immutable; only complete command additions and deletions matter.
    if (key.indexOf('/') >= 0) return;
    if (data.isNull()) self->pendingCommandInbox_.remove(key);
    else self->pendingCommandInbox_[key] = data;
  }
  self->commandInboxDirty_ = true;
}

void FirebaseClientManager::reconcileInterruptedCommand(
    const char* commandId, const Core1ToCore0Snapshot& snap) {
  if (snap.actuatorBusy || snap.hasPendingReports) { commandInboxDirty_ = true; return; }
  const String resultPath = String("commandResults/") + commandId;
  String response;
  if (!httpRequestJson("GET", buildRtdbUrl("/devices/" + String(snap.deviceId) + "/" + resultPath + ".json"),
                       "", response, false)) { commandInboxDirty_ = true; return; }
  JsonDocument result;
  if (deserializeJson(result, response) != DeserializationError::Ok) return;
  const char* state = result["state"] | "";
  JsonDocument patch;
  if (!CommandProtocol::isTerminal(state)) {
    JsonObject failure = patch[resultPath].to<JsonObject>();
    failure["commandId"] = commandId;
    failure["state"] = "FAILED";
    failure["reason"] = "Interrupted or incompatible boot session; never resumed";
    failure["updatedAt"][".sv"] = "timestamp";
    failure["ownershipEpoch"] = snap.ownershipEpoch;
    failure["bootId"] = snap.bootId;
  }
  patch[String("commandRequests/") + commandId] = nullptr;
  String body;
  serializeJson(patch, body);
  if (!httpRequestJson("PATCH", buildRtdbUrl("/devices/" + String(snap.deviceId) + ".json?print=silent"),
                       body, response, false)) commandInboxDirty_ = true;
  Serial.printf("[CMD-DIAG] RECONCILE cmd=%s prior=%s t=%lu\n", commandId, state,
                static_cast<unsigned long>(millis()));
}

size_t FirebaseClientManager::syncPendingCommandsCore0(uint32_t nowMs,
                                                       const Core1ToCore0Snapshot& snap) {
  (void)nowMs;
  const uint32_t pollStartMs = millis();
  if (!commandStream_.connected()) {
    String response;
    if (!httpRequestJson("GET", buildRtdbUrl("/devices/" + String(snap.deviceId) + "/commandRequests.json"),
                         "", response, snap.actuatorBusy)) return 0;
    pendingCommandInbox_.clear();
    if (deserializeJson(pendingCommandInbox_, response) != DeserializationError::Ok) return 0;
  }
  commandInboxDirty_ = false;

  CommandRequest parsedBatch[Config::INBOUND_CMD_QUEUE_CAPACITY];
  size_t parsedCount = 0;

  for (size_t priority = 0; priority < 2; ++priority) {
    for (JsonPair kv : pendingCommandInbox_.as<JsonObject>()) {
      const char* cmdKey = kv.key().c_str();
      if (!cmdKey || cmdKey[0] == '\0') continue;

      JsonObject cmdObj = kv.value().as<JsonObject>();
      const char* type = cmdObj["type"] | "";
      const bool isStop = strcmp(type, "STOP_WATERING") == 0;
      if ((priority == 0) != isStop) continue;
      const char* state = cmdObj["state"] | "PENDING";

      if (strlen(cmdKey) >= sizeof(CommandRequest::commandId)) continue;
      const char* expectedBootId = cmdObj["expectedBootId"] | "";
      const bool sameSession = strcmp(expectedBootId, snap.bootId) == 0;
      if (!sameSession || (strcmp(state, "PROCESSED") == 0 && !isCmdInSnapshotProcessed(snap, cmdKey))) {
        reconcileInterruptedCommand(cmdKey, snap);
        continue;
      }
      if (strcmp(state, "PENDING") != 0 || isCmdInSnapshotProcessed(snap, cmdKey)) continue;

      if (parsedCount >= Config::INBOUND_CMD_QUEUE_CAPACITY) {
        commandInboxDirty_ = true;
        break;
      }

      CommandRequest req;
      req.valid = true;
      snprintf(req.commandId, sizeof(req.commandId), "%s", cmdKey);

      if (strcmp(type, "WATER_CROP") == 0) {
        req.type = CommandType::WATER_CROP;
      } else if (strcmp(type, "STOP_WATERING") == 0) {
        req.type = CommandType::STOP_WATERING;
      } else if (strcmp(type, "CLEAR_EMERGENCY") == 0) {
        req.type = CommandType::CLEAR_EMERGENCY;
      } else if (strcmp(type, "MUTE_BUZZER") == 0) {
        req.type = CommandType::MUTE_BUZZER;
      } else {
        req.type = CommandType::NONE;
      }

      const char* cropStr = cmdObj["crop"] | "none";
      if (strcmp(cropStr, "tomato") == 0) req.crop = CropZoneId::TOMATO;
      else if (strcmp(cropStr, "chili") == 0) req.crop = CropZoneId::CHILI;
      else if (strcmp(cropStr, "eggplant") == 0) req.crop = CropZoneId::EGGPLANT;
      else req.crop = CropZoneId::NONE;

      req.durationMs = cmdObj["durationMs"] | 0UL;
      req.protocolVersion = cmdObj["protocolVersion"] | 0;
      snprintf(req.expectedBootId, sizeof(req.expectedBootId), "%s", expectedBootId);
      req.ownershipEpoch = cmdObj["ownershipEpoch"] | 0;
      req.createdAtMs    = cmdObj["createdAt"] | 0ULL;
      req.expiresAtMs    = cmdObj["expiresAt"] | 0ULL;

      parsedBatch[parsedCount++] = req;
    }
  }


  size_t enqueuedCount = 0;
  const uint32_t receiveLatencyMs = uint32_t(millis() - pollStartMs);
  for (size_t i = 0; i < parsedCount; ++i) {
    // Retry any item whose controller/report mailbox has not consumed it yet.
    commandInboxDirty_ = true;
    if (enqueueInboundCommandFromCore0(parsedBatch[i])) {
      ++enqueuedCount;
      Serial.printf("[CMD-DIAG] RX cmd=%s t=%lu duration=%lu receiveLatency=%lu ms\n",
                    parsedBatch[i].commandId, static_cast<unsigned long>(millis()),
                    static_cast<unsigned long>(parsedBatch[i].durationMs),
                    static_cast<unsigned long>(receiveLatencyMs));
    }
  }
  return enqueuedCount;
}

bool FirebaseClientManager::sendResetAckToBackend(uint32_t nowMs,
                                                  const Core1ToCore0Snapshot& snap) {
  (void)nowMs;
  if (sparkDirectMode_) {
    String url = buildRtdbUrl("/devices/" + String(snap.deviceId) + "/meta.json");
    JsonDocument doc;
    doc["ownershipState"]    = "UNCLAIMED";
    doc["ownerUid"]          = nullptr;
    doc["resetRequired"]     = false;
    doc["lastResetAckEpoch"] = snap.pendingResetTargetEpoch;
    String body, resp;
    serializeJson(doc, body);
    return httpRequestJson("PATCH", url, body, resp, false);
  }

  String url = String(Secrets::BACKEND_FUNCTIONS_BASE_URL) + "/acknowledgeDeviceReset";
  JsonDocument doc;
  doc["deviceId"]          = snap.deviceId;
  doc["deviceAuthSecret"]  = snap.deviceAuthSecret;
  doc["acknowledgedEpoch"] = snap.pendingResetTargetEpoch;

  String body, resp;
  serializeJson(doc, body);
  return httpRequestJson("POST", url, body, resp, false);
}

// ============================================================================
// PERSISTENT RTDB HTTPS KEEP-ALIVE & CREDENTIAL-REDACTED LOGGING
// ============================================================================

void FirebaseClientManager::resetRtdbConnection() {
  if (rtdbHttpActive_) {
    rtdbHttp_.setReuse(false);
    rtdbHttp_.end();
    rtdbHttpActive_ = false;
  }
  rtdbClient_.stop();
}

bool FirebaseClientManager::httpRequestJson(const char* method,
                                            const String& url,
                                            const String& payload,
                                            String& outResponse,
                                            bool actuatorBusy,
                                            int* outHttpCode) {
  if (outHttpCode) *outHttpCode = -1;
  if (WiFi.status() != WL_CONNECTED) {
    resetRtdbConnection();
    return false;
  }

  const bool isHttps = url.startsWith("https://");
  const bool isRtdbHttps =
      isHttps && url.startsWith(Secrets::FIREBASE_RTDB_BASE_URL);

  const uint32_t effectiveTimeoutMs =
      actuatorBusy ? Config::HTTP_ACTIVE_WATERING_TIMEOUT_MS : Config::HTTP_TIMEOUT_MS;
  const int maxRtdbAttempts = actuatorBusy ? 1 : 2;

  if (isRtdbHttps) {
    const uint32_t nowReqMs = millis();
    if (rtdbHttpActive_ && lastRtdbActivityAtMs_ != 0 &&
        uint32_t(nowReqMs - lastRtdbActivityAtMs_) >= 40000UL) {
      resetRtdbConnection();
    }

    for (int attempt = 0; attempt < maxRtdbAttempts; ++attempt) {
      if (!rtdbHttpActive_ || !rtdbClient_.connected()) {
        resetRtdbConnection();
        rtdbClient_.setCACert(kSmartPlantCareRootCaPem);
        rtdbClient_.setHandshakeTimeout(Config::TLS_HANDSHAKE_TIMEOUT_SEC);
      }
      rtdbClient_.setTimeout(effectiveTimeoutMs / 1000 + 1);
      rtdbHttp_.setReuse(true);
      rtdbHttp_.setTimeout(effectiveTimeoutMs);

      if (!rtdbHttp_.begin(rtdbClient_, url)) {
        resetRtdbConnection();
        continue;
      }
      rtdbHttpActive_ = true;
      rtdbHttp_.addHeader("Content-Type", "application/json");
      rtdbHttp_.addHeader("Connection", "keep-alive");

      int statusCode = -1;
      if (strcmp(method, "GET") == 0) statusCode = rtdbHttp_.GET();
      else if (strcmp(method, "POST") == 0) statusCode = rtdbHttp_.POST(payload);
      else if (strcmp(method, "PUT") == 0) statusCode = rtdbHttp_.PUT(payload);
      else if (strcmp(method, "PATCH") == 0) statusCode = rtdbHttp_.PATCH(payload);
      else if (strcmp(method, "DELETE") == 0) statusCode = rtdbHttp_.sendRequest("DELETE");

      if (outHttpCode) *outHttpCode = statusCode;

      if (statusCode >= 200 && statusCode < 300) {
        outResponse = (statusCode == 204) ? "" : rtdbHttp_.getString();
        lastRtdbActivityAtMs_         = millis();
        consecutiveTransportFailures_ = 0;
        firstTransportFailureAtMs_    = 0;
        if (!rtdbClient_.connected()) {
          rtdbHttpActive_ = false;
        }
        return true;
      }

      if (statusCode <= 0) {
        resetRtdbConnection();
        if (attempt + 1 < maxRtdbAttempts) {
          continue;
        }
        if (consecutiveTransportFailures_ < 250) {
          consecutiveTransportFailures_++;
        }
        if (firstTransportFailureAtMs_ == 0) {
          const uint32_t failNow = millis();
          firstTransportFailureAtMs_ = (failNow == 0) ? 1UL : failNow;
        }
        String safeUrl = redactUrlForLog(url);
        Serial.printf("[HTTP] %s transport error (code=%d, streak=%u) for %s\n",
                      method, statusCode,
                      static_cast<unsigned int>(consecutiveTransportFailures_),
                      safeUrl.c_str());
        return false;
      }

      lastRtdbActivityAtMs_         = millis();
      consecutiveTransportFailures_ = 0;
      firstTransportFailureAtMs_    = 0;

      if (statusCode == 401 || statusCode == 403) {
        urgentMetaCheck_ = true;
        if (url.indexOf("/meta.json") >= 0 ||
            (idTokenObtainedAtMs_ != 0 && uint32_t(millis() - idTokenObtainedAtMs_) >= 2400000UL)) {
          idTokenValid_        = false;
          sparkDirectMode_     = false;
          authReadyFlag_       = false;
          idToken_             = "";
          idTokenObtainedAtMs_ = 0;
          lastAuthAttemptAtMs_ = 0;
        }
      }
      String errSnippet = rtdbHttp_.getString();
      if (errSnippet.length() > 100) errSnippet = errSnippet.substring(0, 100);
      errSnippet.replace("\n", " ");
      errSnippet.replace("\r", " ");
      String safeUrl = redactUrlForLog(url);
      Serial.printf("[HTTP] %s failed (code=%d) for %s %s\n",
                    method, statusCode, safeUrl.c_str(), errSnippet.c_str());
      if (!rtdbClient_.connected()) {
        resetRtdbConnection();
      }
      return false;
    }
    return false;
  }

  if (isHttps) {
    resetRtdbConnection();
  }

  const bool isFirebaseAuthHost =
      isHttps && (url.indexOf("googleapis.com") >= 0);
  const uint32_t nonRtdbTimeoutMs =
      (isFirebaseAuthHost && !actuatorBusy) ? Config::HTTP_AUTH_TIMEOUT_MS : effectiveTimeoutMs;
  const uint32_t nonRtdbTlsSec =
      (isFirebaseAuthHost && !actuatorBusy) ? Config::TLS_AUTH_HANDSHAKE_TIMEOUT_SEC
                                            : Config::TLS_HANDSHAKE_TIMEOUT_SEC;

  WiFiClient       plainClient;
  WiFiClientSecure secureClient;
  HTTPClient       http;
  http.setTimeout(nonRtdbTimeoutMs);

  bool began = false;
  if (isHttps) {
    secureClient.setCACert(kSmartPlantCareRootCaPem);
    secureClient.setHandshakeTimeout(nonRtdbTlsSec);
    secureClient.setTimeout(nonRtdbTimeoutMs / 1000 + 1);
    began = http.begin(secureClient, url);
  } else {
    plainClient.setTimeout(nonRtdbTimeoutMs / 1000 + 1);
    began = http.begin(plainClient, url);
  }
  if (!began) {
    return false;
  }

  http.addHeader("Content-Type", "application/json");
  int statusCode = -1;
  if (strcmp(method, "GET") == 0) statusCode = http.GET();
  else if (strcmp(method, "POST") == 0) statusCode = http.POST(payload);
  else if (strcmp(method, "PUT") == 0) statusCode = http.PUT(payload);
  else if (strcmp(method, "PATCH") == 0) statusCode = http.PATCH(payload);
  else if (strcmp(method, "DELETE") == 0) statusCode = http.sendRequest("DELETE");

  if (outHttpCode) *outHttpCode = statusCode;

  if (statusCode >= 200 && statusCode < 300) {
    outResponse = http.getString();
    if (isFirebaseAuthHost) {
      consecutiveTransportFailures_ = 0;
      firstTransportFailureAtMs_    = 0;
    }
    http.end();
    return true;
  }

  if (statusCode <= 0 && isFirebaseAuthHost) {
    if (consecutiveTransportFailures_ < 250) {
      consecutiveTransportFailures_++;
    }
    if (firstTransportFailureAtMs_ == 0) {
      const uint32_t failNow = millis();
      firstTransportFailureAtMs_ = (failNow == 0) ? 1UL : failNow;
    }
  }

  if (isHttps && (statusCode == 401 || statusCode == 403)) {
    idTokenValid_        = false;
    sparkDirectMode_     = false;
    authReadyFlag_       = false;
    idToken_             = "";
    idTokenObtainedAtMs_ = 0;
    lastAuthAttemptAtMs_ = 0;
  }
  String errSnippet = (statusCode > 0) ? http.getString() : String();
  if (errSnippet.length() > 100) errSnippet = errSnippet.substring(0, 100);
  errSnippet.replace("\n", " ");
  errSnippet.replace("\r", " ");
  String safeUrl = redactUrlForLog(url);
  Serial.printf("[HTTP] %s failed (code=%d) for %s %s\n",
                method, statusCode, safeUrl.c_str(), errSnippet.c_str());
  http.end();
  return false;
}

// ============================================================================
// 7-DAY HOURLY & MINUTE HISTORICAL MONITORING & PHT RETENTION (CORE 0)
// ============================================================================

void FirebaseClientManager::syncClockFromServerTimestamp(uint64_t serverEpochMs) {
  if (serverEpochMs < 1700000000000ULL) return;
  struct timeval tv;
  tv.tv_sec  = static_cast<time_t>(serverEpochMs / 1000ULL);
  tv.tv_usec = static_cast<suseconds_t>((serverEpochMs % 1000ULL) * 1000ULL);
  settimeofday(&tv, nullptr);
  Serial.printf("[TIME] Bootstrapped UTC clock from Firebase server timestamp (%llu ms).\n",
                static_cast<unsigned long long>(serverEpochMs));
}

bool FirebaseClientManager::formatPhDateAndHour(uint64_t epochMs,
                                                char* outDateKey,
                                                size_t dateLen,
                                                uint8_t& outHour) const {
  uint16_t dummyMin = 0;
  return formatPhDateHourAndMinute(epochMs, outDateKey, dateLen, outHour, dummyMin);
}

bool FirebaseClientManager::formatPhDateHourAndMinute(uint64_t epochMs,
                                                      char* outDateKey,
                                                      size_t dateLen,
                                                      uint8_t& outHour,
                                                      uint16_t& outMinuteOfDay) const {
  if (epochMs < 1700000000000ULL || !outDateKey || dateLen < 11) {
    return false;
  }
  time_t phSec = static_cast<time_t>(epochMs / 1000ULL) + Config::PHILIPPINES_UTC_OFFSET_SEC;
  struct tm tmPh;
  memset(&tmPh, 0, sizeof(tmPh));
  if (gmtime_r(&phSec, &tmPh) == nullptr) {
    return false;
  }
  snprintf(outDateKey, dateLen, "%04d-%02d-%02d",
           tmPh.tm_year + 1900, tmPh.tm_mon + 1, tmPh.tm_mday);
  outHour        = static_cast<uint8_t>(tmPh.tm_hour);
  outMinuteOfDay = static_cast<uint16_t>(tmPh.tm_hour * 60 + tmPh.tm_min);
  return true;
}

bool FirebaseClientManager::formatPhCutoffDate(uint64_t epochMs,
                                               uint8_t keepDays,
                                               char* outCutoffKey,
                                               size_t cutoffLen) const {
  if (epochMs < 1700000000000ULL || !outCutoffKey || cutoffLen < 11) {
    return false;
  }
  const uint8_t daysBack = (keepDays > 1) ? static_cast<uint8_t>(keepDays - 1) : 0;
  time_t cutoffPhSec = static_cast<time_t>(epochMs / 1000ULL) +
                       Config::PHILIPPINES_UTC_OFFSET_SEC -
                       static_cast<time_t>(daysBack) * 86400L;
  struct tm tmCut;
  memset(&tmCut, 0, sizeof(tmCut));
  if (gmtime_r(&cutoffPhSec, &tmCut) == nullptr) {
    return false;
  }
  snprintf(outCutoffKey, cutoffLen, "%04d-%02d-%02d",
           tmCut.tm_year + 1900, tmCut.tm_mon + 1, tmCut.tm_mday);
  return true;
}

void FirebaseClientManager::addSampleToAccumulator(HourlySensorAccumulator& acc,
                                                   uint64_t nowEpochMs,
                                                   const EnvironmentReading& env,
                                                   const SoilZoneStatus soil[3],
                                                   const ReservoirReading& reservoir,
                                                   const RainGateStatus& rain,
                                                   const WeatherSnapshot& weather) {
  if (acc.firstSeenAtEpochMs == 0 || nowEpochMs < acc.firstSeenAtEpochMs) {
    acc.firstSeenAtEpochMs = nowEpochMs;
  }
  if (nowEpochMs > acc.lastSeenAtEpochMs) {
    acc.lastSeenAtEpochMs = nowEpochMs;
  }
  if (acc.sampleCount < 65000) ++acc.sampleCount;
  if ((rain.rawWet || rain.wetConfirmed) && acc.rainWetSamples < 65000) ++acc.rainWetSamples;
  if (rain.rainSuspensionLatched && acc.rainSuspendedSamples < 65000) ++acc.rainSuspendedSamples;

  if (soil[0].valid && isfinite(soil[0].moisturePct)) { acc.tomatoSum += soil[0].moisturePct; ++acc.tomatoCnt; }
  if (soil[1].valid && isfinite(soil[1].moisturePct)) { acc.chiliSum += soil[1].moisturePct; ++acc.chiliCnt; }
  if (soil[2].valid && isfinite(soil[2].moisturePct)) { acc.eggplantSum += soil[2].moisturePct; ++acc.eggplantCnt; }
  if (env.dhtValid && isfinite(env.temperatureC)) { acc.tempSum += env.temperatureC; ++acc.tempCnt; }
  if (env.dhtValid && isfinite(env.humidityRh)) { acc.humSum += env.humidityRh; ++acc.humCnt; }
  if (env.lightValid && isfinite(env.brightnessPct)) { acc.lightSum += env.brightnessPct; ++acc.lightCnt; }
  if (reservoir.valid && isfinite(reservoir.waterLevelPct) && isfinite(reservoir.airGapInches)) {
    acc.reservoirPctSum += reservoir.waterLevelPct;
    acc.reservoirGapSum += reservoir.airGapInches;
    ++acc.reservoirCnt;
  }
  if (weather.valid && weather.probabilityPct >= 0 && weather.probabilityPct <= 100) {
    acc.rainProbSum += static_cast<double>(weather.probabilityPct);
    ++acc.rainProbCnt;
  }
}

void FirebaseClientManager::addSampleToMinuteAccumulator(MinuteSensorAccumulator& acc,
                                                         uint64_t nowEpochMs,
                                                         const EnvironmentReading& env,
                                                         const SoilZoneStatus soil[3],
                                                         const ReservoirReading& reservoir,
                                                         const RainGateStatus& rain,
                                                         const WeatherSnapshot& weather) {
  if (acc.firstSeenAtEpochMs == 0 || nowEpochMs < acc.firstSeenAtEpochMs) {
    acc.firstSeenAtEpochMs = nowEpochMs;
  }
  if (nowEpochMs > acc.lastSeenAtEpochMs) {
    acc.lastSeenAtEpochMs = nowEpochMs;
  }
  if (acc.sampleCount < 65000) ++acc.sampleCount;
  if (rain.rawWet) {
    acc.rainRawWetAny = true;
    if (acc.rainWetSamples < 250) ++acc.rainWetSamples;
  }
  if (rain.wetConfirmed) acc.rainWetConfirmedAny = true;
  if (rain.rainSuspensionLatched) acc.rainSuspendedAny = true;
  acc.reservoirState = reservoir.state;

  if (soil[0].valid && isfinite(soil[0].moisturePct) && acc.tomatoCnt < 250) { acc.tomatoSum += soil[0].moisturePct; ++acc.tomatoCnt; }
  if (soil[1].valid && isfinite(soil[1].moisturePct) && acc.chiliCnt < 250) { acc.chiliSum += soil[1].moisturePct; ++acc.chiliCnt; }
  if (soil[2].valid && isfinite(soil[2].moisturePct) && acc.eggplantCnt < 250) { acc.eggplantSum += soil[2].moisturePct; ++acc.eggplantCnt; }
  if (env.dhtValid && isfinite(env.temperatureC) && acc.tempCnt < 250) { acc.tempSum += env.temperatureC; ++acc.tempCnt; }
  if (env.dhtValid && isfinite(env.humidityRh) && acc.humCnt < 250) { acc.humSum += env.humidityRh; ++acc.humCnt; }
  if (env.lightValid && isfinite(env.brightnessPct) && acc.lightCnt < 250) { acc.lightSum += env.brightnessPct; ++acc.lightCnt; }
  if (reservoir.valid && isfinite(reservoir.waterLevelPct) && isfinite(reservoir.airGapInches) && acc.reservoirCnt < 250) {
    acc.reservoirPctSum += reservoir.waterLevelPct;
    acc.reservoirGapSum += reservoir.airGapInches;
    ++acc.reservoirCnt;
  }
  if (weather.valid && weather.probabilityPct >= 0 && weather.probabilityPct <= 100 && acc.rainProbCnt < 250) {
    acc.rainProbSum += static_cast<uint32_t>(weather.probabilityPct);
    ++acc.rainProbCnt;
  }
}

void FirebaseClientManager::populateMinuteJson(JsonObject minObj,
                                               const MinuteSensorAccumulator& acc) const {
  minObj["m"]              = acc.minuteOfDay;
  minObj["firstSeenAt"]    = acc.firstSeenAtEpochMs;
  minObj["lastSeenAt"]     = acc.lastSeenAtEpochMs;
  minObj["samples"]        = acc.sampleCount;
  minObj["rainWet"]        = acc.rainRawWetAny || acc.rainWetConfirmedAny;
  minObj["rainConfirmed"]  = acc.rainWetConfirmedAny;
  minObj["rainSuspended"]  = acc.rainSuspendedAny;
  minObj["rainWetSamples"] = acc.rainWetSamples;
  minObj["reservoirState"] = reservoirStateString(acc.reservoirState);

  if (acc.tomatoCnt > 0) setJsonDecimal(minObj["tomatoPct"].to<JsonVariant>(), acc.tomatoSum / acc.tomatoCnt, 1);
  else minObj["tomatoPct"] = nullptr;
  if (acc.chiliCnt > 0) setJsonDecimal(minObj["chiliPct"].to<JsonVariant>(), acc.chiliSum / acc.chiliCnt, 1);
  else minObj["chiliPct"] = nullptr;
  if (acc.eggplantCnt > 0) setJsonDecimal(minObj["eggplantPct"].to<JsonVariant>(), acc.eggplantSum / acc.eggplantCnt, 1);
  else minObj["eggplantPct"] = nullptr;
  if (acc.tempCnt > 0) setJsonDecimal(minObj["temperatureC"].to<JsonVariant>(), acc.tempSum / acc.tempCnt, 1);
  else minObj["temperatureC"] = nullptr;
  if (acc.humCnt > 0) setJsonDecimal(minObj["humidityPct"].to<JsonVariant>(), acc.humSum / acc.humCnt, 1);
  else minObj["humidityPct"] = nullptr;
  if (acc.lightCnt > 0) setJsonDecimal(minObj["lightPct"].to<JsonVariant>(), acc.lightSum / acc.lightCnt, 1);
  else minObj["lightPct"] = nullptr;

  if (acc.reservoirCnt > 0) {
    setJsonDecimal(minObj["reservoirPct"].to<JsonVariant>(), acc.reservoirPctSum / acc.reservoirCnt, 1);
    setJsonDecimal(minObj["reservoirGapIn"].to<JsonVariant>(), acc.reservoirGapSum / acc.reservoirCnt, 2);
  } else {
    minObj["reservoirPct"]   = nullptr;
    minObj["reservoirGapIn"] = nullptr;
  }

  if (acc.rainProbCnt > 0) {
    minObj["rainProbPct"] = static_cast<int>((acc.rainProbSum + acc.rainProbCnt / 2U) / acc.rainProbCnt);
  } else {
    minObj["rainProbPct"] = nullptr;
  }
}

void FirebaseClientManager::inspectExistingCloudHourOnReconnect(const char* dateKey,
                                                                uint8_t hour,
                                                                uint64_t nowEpochMs,
                                                                const char* deviceId) {
  cloudHourInspectedForBoot_ = true;
  if (!deviceId || deviceId[0] == '\0') return;

  char hourKey[4];
  snprintf(hourKey, sizeof(hourKey), "%02u", static_cast<unsigned int>(hour));
  String url = buildRtdbUrl("/deviceHistory/" + String(deviceId) +
                            "/days/" + String(dateKey) + "/hours/" + String(hourKey) + ".json");
  String resp;
  if (!httpRequestJson("GET", url, "", resp, false) || resp.length() < 4 || resp == "null") {
    return;
  }

  JsonDocument doc;
  if (deserializeJson(doc, resp) != DeserializationError::Ok || !doc.is<JsonObject>()) {
    return;
  }

  const uint64_t existingFirst = doc["firstSeenAt"] | 0ULL;
  const uint64_t existingLast  = doc["lastSeenAt"] | 0ULL;
  const uint8_t  existingGaps  = static_cast<uint8_t>(doc["gapCount"] | 0);

  uint8_t maxSegIdxPlusOne = 0;
  JsonObject segs = doc["segments"];
  if (!segs.isNull()) {
    for (JsonPair kv : segs) {
      const char* k = kv.key().c_str();
      if (k && k[0] == 's' && k[1] >= '0' && k[1] <= '9') {
        uint8_t idx = static_cast<uint8_t>(atoi(k + 1));
        if (idx + 1 > maxSegIdxPlusOne) maxSegIdxPlusOne = static_cast<uint8_t>(idx + 1);
      }
    }
  } else if (existingLast > 1700000000000ULL) {
    maxSegIdxPlusOne = 1;
  }

  if (existingFirst > 1700000000000ULL && existingFirst < nowEpochMs) {
    hourAcc_.firstSeenAtEpochMs = existingFirst;
  }

  if (existingLast > 1700000000000ULL && nowEpochMs > existingLast) {
    const uint64_t gapMs = nowEpochMs - existingLast;
    if (gapMs >= Config::HISTORY_INTRA_HOUR_GAP_MS) {
      activeHourGapCount_ = static_cast<uint8_t>(existingGaps + 1);
      activeSegIdx_       = (maxSegIdxPlusOne < Config::HISTORY_MAX_SEGMENTS_PER_HOUR)
                                ? maxSegIdxPlusOne
                                : static_cast<uint8_t>(Config::HISTORY_MAX_SEGMENTS_PER_HOUR - 1);
    } else {
      activeHourGapCount_ = existingGaps;
      activeSegIdx_       = (maxSegIdxPlusOne < Config::HISTORY_MAX_SEGMENTS_PER_HOUR)
                                ? maxSegIdxPlusOne
                                : static_cast<uint8_t>(Config::HISTORY_MAX_SEGMENTS_PER_HOUR - 1);
    }
  }
}

void FirebaseClientManager::recordLiveSampleForHistoryCore0(uint32_t nowMs,
                                                            const Core1ToCore0Snapshot& snap) {
  (void)nowMs;
  if (snap.ownershipState != OwnershipState::OWNED) return;

  const uint64_t nowEpochMs = currentEpochMs();
  if (nowEpochMs < 1700000000000ULL) return;

  char dateKey[12]     = {0};
  uint8_t hour         = 0;
  uint16_t minuteOfDay = 0;
  if (!formatPhDateHourAndMinute(nowEpochMs, dateKey, sizeof(dateKey), hour, minuteOfDay)) {
    return;
  }

  const bool minuteChanged =
      !activeMinuteValid_ ||
      (strcmp(activeMinuteDateKey_, dateKey) != 0) ||
      (activeMinuteOfDay_ != minuteOfDay);

  if (minuteChanged) {
    if (activeMinuteValid_ && activeMinuteDirty_ && minuteAcc_.sampleCount > 0) {
      completedMinuteAcc_ = minuteAcc_;
      snprintf(completedMinuteDateKey_, sizeof(completedMinuteDateKey_), "%s", activeMinuteDateKey_);
      completedMinutePending_ = true;
    }
    snprintf(activeMinuteDateKey_, sizeof(activeMinuteDateKey_), "%s", dateKey);
    activeMinuteOfDay_ = minuteOfDay;
    minuteAcc_.reset(minuteOfDay);
    activeMinuteValid_ = true;
  }
  addSampleToMinuteAccumulator(
      minuteAcc_, nowEpochMs, snap.env, snap.soil, snap.reservoir, snap.rain, snap.weather);
  activeMinuteDirty_ = true;

  const bool slotChanged =
      !activeHistValid_ ||
      (strcmp(activeHistDateKey_, dateKey) != 0) ||
      (activeHistHour_ != hour);

  if (slotChanged) {
    if (activeHistValid_ && activeHistDirty_ && segAcc_.sampleCount > 0) {
      if (!snap.actuatorBusy) {
        flushHourlyAccumulatorToRtdb(snap.deviceId,
                                     activeHistDateKey_,
                                     activeHistHour_,
                                     activeSegIdx_,
                                     activeHourGapCount_,
                                     segAcc_,
                                     hourAcc_);
      } else {
        // Stash completed hour accumulator so watering never loses the hour rollover flush
        snprintf(pendingHourDateKey_, sizeof(pendingHourDateKey_), "%s", activeHistDateKey_);
        pendingHourVal_      = activeHistHour_;
        pendingHourSegIdx_   = activeSegIdx_;
        pendingHourGapCount_ = activeHourGapCount_;
        pendingHourAcc_      = hourAcc_;
        pendingHourSegAcc_   = segAcc_;
        pendingHourFlush_    = true;
      }
    }

    snprintf(activeHistDateKey_, sizeof(activeHistDateKey_), "%s", dateKey);
    activeHistHour_               = hour;
    activeSegIdx_                 = 0;
    activeHourGapCount_           = 0;
    hourAcc_.reset();
    segAcc_.reset();
    activeHistValid_              = true;
    activeSegNeedsImmediateFlush_ = true;
  } else if (segAcc_.lastSeenAtEpochMs > 1700000000000ULL &&
             nowEpochMs > segAcc_.lastSeenAtEpochMs &&
             (nowEpochMs - segAcc_.lastSeenAtEpochMs) >= Config::HISTORY_INTRA_HOUR_GAP_MS) {
    if (activeHistDirty_ && segAcc_.sampleCount > 0 && !snap.actuatorBusy) {
      flushHourlyAccumulatorToRtdb(snap.deviceId,
                                   activeHistDateKey_,
                                   activeHistHour_,
                                   activeSegIdx_,
                                   activeHourGapCount_,
                                   segAcc_,
                                   hourAcc_);
    }
    if (activeSegIdx_ + 1 < Config::HISTORY_MAX_SEGMENTS_PER_HOUR) ++activeSegIdx_;
    ++activeHourGapCount_;
    segAcc_.reset();
    activeSegNeedsImmediateFlush_ = true;
  }

  addSampleToAccumulator(
      hourAcc_, nowEpochMs, snap.env, snap.soil, snap.reservoir, snap.rain, snap.weather);
  addSampleToAccumulator(
      segAcc_, nowEpochMs, snap.env, snap.soil, snap.reservoir, snap.rain, snap.weather);
  activeHistDirty_ = true;
}

bool FirebaseClientManager::flushSingleMinuteToRtdb(const char* deviceId,
                                                    const char* dateKey,
                                                    const MinuteSensorAccumulator& minAcc) {
  if (!deviceId || deviceId[0] == '\0' || !dateKey || dateKey[0] == '\0' || minAcc.sampleCount == 0) {
    return false;
  }
  const uint16_t hr = minAcc.minuteOfDay / 60;
  const uint16_t mn = minAcc.minuteOfDay % 60;
  char minKey[8];
  snprintf(minKey, sizeof(minKey), "%02u%02u",
           static_cast<unsigned int>(hr), static_cast<unsigned int>(mn));

  JsonDocument doc;
  populateMinuteJson(doc.to<JsonObject>(), minAcc);
  String body, resp;
  serializeJson(doc, body);

  String url = buildRtdbUrl("/deviceHistory/" + String(deviceId) +
                            "/minuteDays/" + String(dateKey) + "/" + String(minKey) + ".json?print=silent");
  return httpRequestJson("PUT", url, body, resp, false);
}

bool FirebaseClientManager::flushHourlyAccumulatorToRtdb(
    const char* deviceId,
    const char* dateKey,
    uint8_t hour,
    uint8_t segIdx,
    uint8_t gapCount,
    const HourlySensorAccumulator& segAcc,
    const HourlySensorAccumulator& hourAcc,
    const char* optMinDateKey,
    const MinuteSensorAccumulator* optMinAcc) {
  if (!deviceId || deviceId[0] == '\0' || !dateKey || dateKey[0] == '\0' || segAcc.sampleCount == 0) {
    return false;
  }

  char hourKey[4];
  snprintf(hourKey, sizeof(hourKey), "%02u", static_cast<unsigned int>(hour));
  char segKey[8];
  snprintf(segKey, sizeof(segKey), "s%u", static_cast<unsigned int>(segIdx));

  JsonDocument patchDoc;
  String dayPrefix  = "days/" + String(dateKey);
  String hourPrefix = dayPrefix + "/hours/" + String(hourKey);

  patchDoc[dayPrefix + "/dateKey"]          = dateKey;
  patchDoc[dayPrefix + "/updatedAt"][".sv"] = "timestamp";

  JsonObject segObj = patchDoc[hourPrefix + "/segments/" + String(segKey)].to<JsonObject>();
  segObj["startAt"] = segAcc.firstSeenAtEpochMs;
  segObj["endAt"]   = segAcc.lastSeenAtEpochMs;
  segObj["samples"] = segAcc.sampleCount;

  if (segAcc.tomatoCnt > 0) setJsonDecimal(segObj["tomatoPct"].to<JsonVariant>(), segAcc.tomatoSum / segAcc.tomatoCnt, 1);
  else segObj["tomatoPct"] = nullptr;
  if (segAcc.chiliCnt > 0) setJsonDecimal(segObj["chiliPct"].to<JsonVariant>(), segAcc.chiliSum / segAcc.chiliCnt, 1);
  else segObj["chiliPct"] = nullptr;
  if (segAcc.eggplantCnt > 0) setJsonDecimal(segObj["eggplantPct"].to<JsonVariant>(), segAcc.eggplantSum / segAcc.eggplantCnt, 1);
  else segObj["eggplantPct"] = nullptr;
  if (segAcc.tempCnt > 0) setJsonDecimal(segObj["temperatureC"].to<JsonVariant>(), segAcc.tempSum / segAcc.tempCnt, 1);
  else segObj["temperatureC"] = nullptr;
  if (segAcc.humCnt > 0) setJsonDecimal(segObj["humidityPct"].to<JsonVariant>(), segAcc.humSum / segAcc.humCnt, 1);
  else segObj["humidityPct"] = nullptr;
  if (segAcc.lightCnt > 0) setJsonDecimal(segObj["lightPct"].to<JsonVariant>(), segAcc.lightSum / segAcc.lightCnt, 1);
  else segObj["lightPct"] = nullptr;
  if (segAcc.reservoirCnt > 0) {
    setJsonDecimal(segObj["reservoirPct"].to<JsonVariant>(), segAcc.reservoirPctSum / segAcc.reservoirCnt, 1);
    setJsonDecimal(segObj["reservoirGapIn"].to<JsonVariant>(), segAcc.reservoirGapSum / segAcc.reservoirCnt, 2);
  } else {
    segObj["reservoirPct"]   = nullptr;
    segObj["reservoirGapIn"] = nullptr;
  }
  if (segAcc.rainProbCnt > 0) {
    segObj["rainProbPct"] = static_cast<int>(lround(segAcc.rainProbSum / segAcc.rainProbCnt));
  } else {
    segObj["rainProbPct"] = nullptr;
  }

  patchDoc[hourPrefix + "/hour"]                 = hour;
  patchDoc[hourPrefix + "/firstSeenAt"]          = hourAcc.firstSeenAtEpochMs;
  patchDoc[hourPrefix + "/lastSeenAt"]           = hourAcc.lastSeenAtEpochMs;
  patchDoc[hourPrefix + "/sampleCount"]          = hourAcc.sampleCount;
  patchDoc[hourPrefix + "/gapCount"]             = gapCount;
  patchDoc[hourPrefix + "/rainWetSamples"]       = hourAcc.rainWetSamples;
  patchDoc[hourPrefix + "/rainSuspendedSamples"] = hourAcc.rainSuspendedSamples;

  if (hourAcc.tomatoCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/tomatoPct"].to<JsonVariant>(), hourAcc.tomatoSum / hourAcc.tomatoCnt, 1);
  else patchDoc[hourPrefix + "/tomatoPct"] = nullptr;
  if (hourAcc.chiliCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/chiliPct"].to<JsonVariant>(), hourAcc.chiliSum / hourAcc.chiliCnt, 1);
  else patchDoc[hourPrefix + "/chiliPct"] = nullptr;
  if (hourAcc.eggplantCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/eggplantPct"].to<JsonVariant>(), hourAcc.eggplantSum / hourAcc.eggplantCnt, 1);
  else patchDoc[hourPrefix + "/eggplantPct"] = nullptr;
  if (hourAcc.tempCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/temperatureC"].to<JsonVariant>(), hourAcc.tempSum / hourAcc.tempCnt, 1);
  else patchDoc[hourPrefix + "/temperatureC"] = nullptr;
  if (hourAcc.humCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/humidityPct"].to<JsonVariant>(), hourAcc.humSum / hourAcc.humCnt, 1);
  else patchDoc[hourPrefix + "/humidityPct"] = nullptr;
  if (hourAcc.lightCnt > 0) setJsonDecimal(patchDoc[hourPrefix + "/lightPct"].to<JsonVariant>(), hourAcc.lightSum / hourAcc.lightCnt, 1);
  else patchDoc[hourPrefix + "/lightPct"] = nullptr;
  if (hourAcc.reservoirCnt > 0) {
    setJsonDecimal(patchDoc[hourPrefix + "/reservoirPct"].to<JsonVariant>(), hourAcc.reservoirPctSum / hourAcc.reservoirCnt, 1);
    setJsonDecimal(patchDoc[hourPrefix + "/reservoirGapIn"].to<JsonVariant>(), hourAcc.reservoirGapSum / hourAcc.reservoirCnt, 2);
  } else {
    patchDoc[hourPrefix + "/reservoirPct"]   = nullptr;
    patchDoc[hourPrefix + "/reservoirGapIn"] = nullptr;
  }
  if (hourAcc.rainProbCnt > 0) {
    patchDoc[hourPrefix + "/rainProbPct"] = static_cast<int>(lround(hourAcc.rainProbSum / hourAcc.rainProbCnt));
  } else {
    patchDoc[hourPrefix + "/rainProbPct"] = nullptr;
  }

  if (optMinAcc != nullptr && optMinAcc->sampleCount > 0 && optMinDateKey && optMinDateKey[0] != '\0') {
    const uint16_t mHr = optMinAcc->minuteOfDay / 60;
    const uint16_t mMn = optMinAcc->minuteOfDay % 60;
    char minKey[8];
    snprintf(minKey, sizeof(minKey), "%02u%02u",
             static_cast<unsigned int>(mHr), static_cast<unsigned int>(mMn));
    String minPath = "minuteDays/" + String(optMinDateKey) + "/" + String(minKey);
    populateMinuteJson(patchDoc[minPath].to<JsonObject>(), *optMinAcc);
  }

  String body, resp;
  body.reserve(2048);
  serializeJson(patchDoc, body);
  String url = buildRtdbUrl("/deviceHistory/" + String(deviceId) + ".json?print=silent");
  return httpRequestJson("PATCH", url, body, resp, false);
}

void FirebaseClientManager::flushStagedIrrigationHistoryCore0(
    uint32_t nowMs,
    const Core1ToCore0Snapshot& snap) {
  const uint64_t nowEpochMs = currentEpochMs();
  if (nowEpochMs < 1700000000000ULL) return;

  IrrigationHistoryRecord rec;
  bool hasRec = false;
  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
    if (stagedHistoryStatus_ == StagedStatus::READY_FOR_CORE0) {
      rec    = stagedHistory_;
      hasRec = true;
    }
    xSemaphoreGive(mailboxMutex_);
  }
  if (!hasRec) return;

  char cutoffKey[12] = {0};
  formatPhCutoffDate(nowEpochMs, Config::HISTORY_RETENTION_DAYS, cutoffKey, sizeof(cutoffKey));

  uint64_t resolvedEndEpoch = rec.endedAtEpochMs;
  if (resolvedEndEpoch < 1700000000000ULL) {
    const uint32_t ageMs = uint32_t(nowMs - rec.endedAtUptimeMs);
    resolvedEndEpoch = (nowEpochMs > ageMs) ? (nowEpochMs - ageMs) : nowEpochMs;
  }
  uint64_t resolvedStartEpoch = rec.startedAtEpochMs;
  if (resolvedStartEpoch < 1700000000000ULL) {
    resolvedStartEpoch = (resolvedEndEpoch > rec.durationMs)
                             ? (resolvedEndEpoch - rec.durationMs)
                             : resolvedEndEpoch;
  }

  char dateKey[12]     = {0};
  uint8_t hour         = 0;
  uint16_t minuteOfDay = 0;
  if (!formatPhDateHourAndMinute(resolvedStartEpoch, dateKey, sizeof(dateKey), hour, minuteOfDay) ||
      (cutoffKey[0] != '\0' && strcmp(dateKey, cutoffKey) < 0)) {
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
      stagedHistoryStatus_ = StagedStatus::FAILED_PERMANENT;
      xSemaphoreGive(mailboxMutex_);
    }
    return;
  }

  char stableId[56];
  snprintf(stableId, sizeof(stableId), "irr_%llu_%s",
           static_cast<unsigned long long>(resolvedStartEpoch),
           rec.crop);

  JsonDocument doc;
  doc["irrigationId"]    = stableId;
  doc["crop"]            = rec.crop;
  doc["trigger"]         = rec.isManual ? "MANUAL" : "AUTO";
  doc["status"]          = rec.completed ? "COMPLETED" : "ABORTED";
  doc["reason"]          = rec.reason;
  doc["startedAt"]       = resolvedStartEpoch;
  doc["endedAt"]         = resolvedEndEpoch;
  doc["hour"]            = hour;
  doc["minuteOfDay"]     = minuteOfDay;
  doc["durationMs"]      = rec.durationMs;
  doc["recordedOffline"] = rec.recordedOffline;
  doc["ownershipEpoch"]  = snap.ownershipEpoch;
  if (isfinite(rec.startMoisturePct)) setJsonDecimal(doc["startMoisturePct"].to<JsonVariant>(), rec.startMoisturePct, 1);
  else doc["startMoisturePct"] = nullptr;
  if (isfinite(rec.endMoisturePct)) setJsonDecimal(doc["endMoisturePct"].to<JsonVariant>(), rec.endMoisturePct, 1);
  else doc["endMoisturePct"] = nullptr;

  String body, resp;
  body.reserve(512);
  serializeJson(doc, body);
  String url = buildRtdbUrl("/deviceHistory/" + String(snap.deviceId) +
                            "/days/" + String(dateKey) +
                            "/irrigations/" + String(stableId) + ".json");
  int histHttpCode = 0;
  const bool ok = httpRequestJson("PUT", url, body, resp, false, &histHttpCode);
  if (ok) {
    JsonDocument dayMeta;
    dayMeta["dateKey"]          = dateKey;
    dayMeta["updatedAt"][".sv"] = "timestamp";
    String metaBody, metaResp;
    serializeJson(dayMeta, metaBody);
    String metaUrl = buildRtdbUrl("/deviceHistory/" + String(snap.deviceId) +
                                  "/days/" + String(dateKey) + ".json");
    httpRequestJson("PATCH", metaUrl, metaBody, metaResp, false);
  }

  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(15)) == pdTRUE) {
    if (ok) {
      stagedHistoryStatus_ = StagedStatus::SENT_OK;
      syncSuccessDelta_++;
    } else if (histHttpCode >= 400 && histHttpCode < 500 &&
               histHttpCode != 401 && histHttpCode != 403 && histHttpCode != 429) {
      stagedHistoryStatus_ = StagedStatus::FAILED_PERMANENT;
      syncFailDelta_++;
    } else {
      stagedHistoryStatus_ = StagedStatus::FAILED_TRANSIENT;
      syncFailDelta_++;
    }
    xSemaphoreGive(mailboxMutex_);
  }
}

void FirebaseClientManager::pruneExpiredHistoryDaysIfDue(uint32_t nowMs,
                                                         uint64_t nowEpochMs,
                                                         const Core1ToCore0Snapshot& snap) {
  if (nowEpochMs < 1700000000000ULL || snap.deviceId[0] == '\0') return;

  char todayKey[12]  = {0};
  char cutoffKey[12] = {0};
  uint8_t dummyHour  = 0;
  if (!formatPhDateAndHour(nowEpochMs, todayKey, sizeof(todayKey), dummyHour) ||
      !formatPhCutoffDate(nowEpochMs, Config::HISTORY_RETENTION_DAYS, cutoffKey, sizeof(cutoffKey))) {
    return;
  }

  if (strcmp(lastPrunedDateKey_, todayKey) == 0) return;
  if (lastPruneAttemptAtMs_ != 0 && uint32_t(nowMs - lastPruneAttemptAtMs_) < 60000UL) return;
  lastPruneAttemptAtMs_ = (nowMs == 0) ? 1UL : nowMs;

  const char* buckets[2] = {"days", "minuteDays"};
  for (int b = 0; b < 2; ++b) {
    String shallowUrl = buildRtdbUrl("/deviceHistory/" + String(snap.deviceId) +
                                     "/" + String(buckets[b]) + ".json?shallow=true");
    String resp;
    if (!httpRequestJson("GET", shallowUrl, "", resp, false)) return;

    if (resp.length() > 2 && resp != "null") {
      JsonDocument doc;
      if (deserializeJson(doc, resp) == DeserializationError::Ok && doc.is<JsonObject>()) {
        for (JsonPair kv : doc.as<JsonObject>()) {
          const char* dayKey = kv.key().c_str();
          if (dayKey && strlen(dayKey) == 10 && strcmp(dayKey, cutoffKey) < 0) {
            String delUrl = buildRtdbUrl("/deviceHistory/" + String(snap.deviceId) +
                                         "/" + String(buckets[b]) + "/" + String(dayKey) + ".json");
            String delResp;
            if (httpRequestJson("DELETE", delUrl, "", delResp, false)) {
              Serial.printf("[HIST] Pruned expired %s/%s (cutoff %s).\n", buckets[b], dayKey, cutoffKey);
            }
          }
        }
      }
    }
  }

  snprintf(lastPrunedDateKey_, sizeof(lastPrunedDateKey_), "%s", todayKey);
  JsonDocument rootMeta;
  rootMeta["ownershipEpoch"] = snap.ownershipEpoch;
  rootMeta["lastPrunedDate"] = todayKey;
  String rootBody, rootResp;
  serializeJson(rootMeta, rootBody);
  String rootUrl = buildRtdbUrl("/deviceHistory/" + String(snap.deviceId) + ".json");
  httpRequestJson("PATCH", rootUrl, rootBody, rootResp, false);
}

void FirebaseClientManager::serviceHistorySyncAndRetentionCore0(
    uint32_t nowMs,
    const Core1ToCore0Snapshot& snap) {
  if (snap.actuatorBusy || snap.ownershipState != OwnershipState::OWNED) return;

  bool hasStagedHist = false;
  if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
    hasStagedHist = (stagedHistoryStatus_ == StagedStatus::READY_FOR_CORE0);
    xSemaphoreGive(mailboxMutex_);
  }
  if (hasStagedHist) {
    flushStagedIrrigationHistoryCore0(nowMs, snap);
    return;
  }

  if (activeHistValid_ && !cloudHourInspectedForBoot_) {
    inspectExistingCloudHourOnReconnect(
        activeHistDateKey_, activeHistHour_, segAcc_.firstSeenAtEpochMs, snap.deviceId);
    return;
  }

  if (pendingHourFlush_ && pendingHourSegAcc_.sampleCount > 0) {
    if (flushHourlyAccumulatorToRtdb(snap.deviceId,
                                     pendingHourDateKey_,
                                     pendingHourVal_,
                                     pendingHourSegIdx_,
                                     pendingHourGapCount_,
                                     pendingHourSegAcc_,
                                     pendingHourAcc_)) {
      pendingHourFlush_ = false;
    }
    return;
  }

  if (completedMinutePending_ && completedMinuteAcc_.sampleCount > 0) {
    bool flushedOk = false;
    if (activeHistValid_ && activeHistDirty_ && segAcc_.sampleCount > 0) {
      flushedOk = flushHourlyAccumulatorToRtdb(snap.deviceId,
                                               activeHistDateKey_,
                                               activeHistHour_,
                                               activeSegIdx_,
                                               activeHourGapCount_,
                                               segAcc_,
                                               hourAcc_,
                                               completedMinuteDateKey_,
                                               &completedMinuteAcc_);
      if (flushedOk) {
        activeHistDirty_              = false;
        activeSegNeedsImmediateFlush_ = false;
        lastHistoryFlushAtMs_         = (nowMs == 0) ? 1UL : nowMs;
      }
    } else {
      flushedOk = flushSingleMinuteToRtdb(snap.deviceId, completedMinuteDateKey_, completedMinuteAcc_);
    }
    if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
      if (flushedOk) {
        completedMinutePending_ = false;
        syncSuccessDelta_++;
      } else {
        syncFailDelta_++;
      }
      xSemaphoreGive(mailboxMutex_);
    }
    return;
  }

  const bool periodicDue =
      (lastHistoryFlushAtMs_ == 0) ||
      (uint32_t(nowMs - lastHistoryFlushAtMs_) >= Config::INTERVAL_HISTORY_FLUSH_MS);

  if (activeHistValid_ && activeHistDirty_ && segAcc_.sampleCount > 0 &&
      (activeSegNeedsImmediateFlush_ || periodicDue)) {
    const MinuteSensorAccumulator* liveMinPtr =
        (activeMinuteValid_ && activeMinuteDirty_ && minuteAcc_.sampleCount > 0)
            ? &minuteAcc_
            : nullptr;
    if (flushHourlyAccumulatorToRtdb(snap.deviceId,
                                     activeHistDateKey_,
                                     activeHistHour_,
                                     activeSegIdx_,
                                     activeHourGapCount_,
                                     segAcc_,
                                     hourAcc_,
                                     activeMinuteDateKey_,
                                     liveMinPtr)) {
      activeHistDirty_ = false;
      if (liveMinPtr != nullptr) activeMinuteDirty_ = false;
      activeSegNeedsImmediateFlush_ = false;
      lastHistoryFlushAtMs_         = (nowMs == 0) ? 1UL : nowMs;
      if (mailboxMutex_ && xSemaphoreTake(mailboxMutex_, pdMS_TO_TICKS(10)) == pdTRUE) {
        syncSuccessDelta_++;
        xSemaphoreGive(mailboxMutex_);
      }
    }
    return;
  }

  pruneExpiredHistoryDaysIfDue(nowMs, currentEpochMs(), snap);
}
