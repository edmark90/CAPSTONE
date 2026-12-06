// Compile the production controller and SSE parser with deterministic hardware/clock adapters.
#include "IrrigationController.h"
#include "CommandStream.h"
#include <cassert>
#include <iostream>
#include <vector>

uint32_t testMillis = 100;
bool reservoirAllowed = true;
bool rainSuspended = false;
SoilZoneStatus testSoil[3];
std::vector<uint32_t> pumpDurations;

void RelayController::begin(bool activeLow, bool loads) { activeLow_ = activeLow; physicalLoadsEnabled_ = loads; emergencyAllOff(); }
void RelayController::emergencyAllOff(const char*) { setPump(false); closeAllValves(); }
void RelayController::closeAllValves(const char*) { for (auto& valve : valveOn_) valve = false; activeValve_ = CropZoneId::NONE; }
bool RelayController::openSingleValve(CropZoneId zone, const char*) {
  closeAllValves(); activeValve_ = zone; valveOn_[static_cast<int>(zone)] = true; lastValveOnAtMs_ = millis(); return true;
}
bool RelayController::setPump(bool on, const char*) {
  if (on && (activeValve_ == CropZoneId::NONE || !physicalLoadsEnabled_)) return false;
  if (on && !pumpCommandedOn_) lastPumpOnAtMs_ = millis();
  if (!on && pumpCommandedOn_) pumpDurations.push_back(uint32_t(millis() - lastPumpOnAtMs_));
  pumpCommandedOn_ = on; return true;
}
bool RelayController::verifyHardwareConsistency() { return !pumpCommandedOn_ || activeValve_ != CropZoneId::NONE; }
void BuzzerManager::triggerEventTransition(BuzzerEventId) {}
void BuzzerManager::clearEventLatch(BuzzerEventId) {}
void BuzzerManager::setMuted(bool muted) { muted_ = muted; }
bool EventNotificationManager::enqueueEvent(const char*, EventSeverity, const char*, const char*, const char*, float, const char*) { return true; }
void ReservoirManager::begin() { reading_.valid = true; reading_.waterLevelPct = 80; }
bool ReservoirManager::isPumpAllowed(uint32_t) const { return reservoirAllowed; }
const char* ReservoirManager::blockReason(uint32_t) const { return "Reservoir empty"; }
bool RainWeatherManager::isIrrigationSuspendedByRain(const RuntimeConfig& cfg) const { return cfg.mode == DeviceMode::OUTDOOR && rainSuspended; }
bool RainWeatherManager::isAutoWateringAllowedByWeather(const RuntimeConfig& cfg) const { return !isIrrigationSuspendedByRain(cfg); }
const SoilZoneStatus& SoilMoistureManager::zoneStatus(CropZoneId zone) const { return testSoil[static_cast<int>(zone)]; }
void SoilMoistureManager::recordZoneWatered(CropZoneId zone, uint32_t now) { testSoil[static_cast<int>(zone)].lastWateredAtMs = now; }

struct Rig {
  RelayController relays;
  SoilMoistureManager soil;
  ReservoirManager reservoir;
  RainWeatherManager rain;
  BuzzerManager buzzer;
  EventNotificationManager events;
  IrrigationController irrigation;
  RuntimeConfig cfg;
  Rig(bool clearNvs = true) {
    if (clearNvs) testNvs.clear();
    testNvsWritable = true; reservoirAllowed = true; rainSuspended = false; pumpDurations.clear();
    for (auto& zone : testSoil) { zone = SoilZoneStatus{}; zone.valid = true; zone.moisturePct = 20; }
    cfg.autoIrrigationEnabled = false;
    relays.begin(); reservoir.begin();
    irrigation.begin(&relays, &soil, &reservoir, &rain, &buzzer, &events);
    irrigation.setBootId("boot-a"); irrigation.setNetworkOnline(true);
    advance(3600);
  }
  void advance(uint32_t duration) {
    for (uint32_t elapsed = 0; elapsed < duration; elapsed += 25) {
      testMillis += 25;
      irrigation.updateWallClockEpochMs(1800000000000ULL + millis());
      irrigation.serviceSafetyInterlocks(millis(), cfg, OwnershipState::OWNED);
      irrigation.advanceStateMachine(millis(), cfg, OwnershipState::OWNED);
    }
  }
  CommandRequest command(const char* id = "cmd", uint32_t duration = 4000) {
    CommandRequest cmd;
    cmd.valid = true; snprintf(cmd.commandId, sizeof(cmd.commandId), "%s", id);
    cmd.type = CommandType::WATER_CROP; cmd.crop = CropZoneId::TOMATO;
    cmd.durationMs = duration; cmd.ownershipEpoch = 1; cmd.protocolVersion = 2;
    snprintf(cmd.expectedBootId, sizeof(cmd.expectedBootId), "boot-a");
    cmd.createdAtMs = 1800000000000ULL + millis(); cmd.expiresAtMs = cmd.createdAtMs + CommandProtocol::TTL_MS;
    return cmd;
  }
  void send(const CommandRequest& cmd) { irrigation.handleCommand(cmd, millis(), 1800000000000ULL + millis(), 1, cfg, OwnershipState::OWNED); }
  std::vector<CommandExecutionReport> reports() {
    std::vector<CommandExecutionReport> records;
    CommandExecutionReport report;
    while (irrigation.popPendingCommandReport(report)) records.push_back(report);
    return records;
  }
};

int main() {
  int passed = 0;
  for (auto duration : {4000U, 8000U, 12000U}) {
    Rig rig;
    const auto cmd = rig.command("normal", duration);
    rig.send(cmd); rig.send(cmd);
    rig.advance(duration + 1600);
    assert(!rig.relays.isPumpOn());
    assert(pumpDurations.size() == 1 && pumpDurations[0] == duration);
    const auto reports = rig.reports();
    assert(reports.size() == 3);
    assert(std::string(reports[0].state) == "ACKNOWLEDGED");
    assert(std::string(reports[1].state) == "RUNNING");
    assert(std::string(reports[2].state) == "COMPLETED");
    assert(reports[2].executionDurationMs == duration);
    ++passed;
  }
  for (int change = 0; change < 5; ++change) {
    Rig rig; auto cmd = rig.command();
    if (change == 0) cmd.expiresAtMs = cmd.createdAtMs - 1;
    if (change == 1) snprintf(cmd.expectedBootId, sizeof(cmd.expectedBootId), "old-boot");
    if (change == 2) cmd.protocolVersion = 0;
    if (change == 3) reservoirAllowed = false;
    if (change == 4) testNvsWritable = false;
    rig.send(cmd); rig.advance(18000);
    assert(pumpDurations.empty() && !rig.relays.isPumpOn());
    assert(CommandProtocol::isTerminal(rig.reports().back().state)); ++passed;
  }
  { Rig rig; rig.send(rig.command()); rig.advance(500); rig.irrigation.setNetworkOnline(false);
    rig.advance(18000); assert(pumpDurations.empty()); ++passed; }
  { Rig rig; rig.send(rig.command()); rig.advance(2000); assert(rig.relays.isPumpOn());
    rig.irrigation.setNetworkOnline(false); rig.advance(6000);
    assert(pumpDurations.size() == 1 && pumpDurations[0] == 4000); ++passed; }
  { Rig rig; rig.send(rig.command()); rig.advance(2200); reservoirAllowed = false; rig.advance(800);
    assert(!rig.relays.isPumpOn() && pumpDurations[0] < 4000);
    assert(std::string(rig.reports().back().state) == "FAILED"); ++passed; }
  for (uint32_t restartAt : {0U, 500U, 2200U, 6000U}) {
    Rig rig; auto cmd = rig.command("restart"); rig.send(cmd); rig.advance(restartAt);
    Rig reboot(false); reboot.irrigation.setBootId("boot-b");
    reboot.send(cmd); reboot.advance(16000); assert(!reboot.relays.isPumpOn() && pumpDurations.empty()); ++passed;
  }
  { Rig rig; rig.send(rig.command()); rig.advance(2000);
    auto stop = rig.command("stop"); stop.type = CommandType::STOP_WATERING; rig.send(stop); rig.advance(800);
    assert(!rig.relays.isPumpOn()); const auto records = rig.reports();
    bool cancelled = false; for (const auto& record : records) cancelled |= std::string(record.state) == "CANCELLED";
    assert(cancelled); ++passed; }
  { Rig rig; rig.cfg.autoIrrigationEnabled = true; reservoirAllowed = false;
    for (auto& soil : testSoil) soil.needsWater = true;
    rig.advance(16000); assert(!rig.relays.isPumpOn() && pumpDurations.empty());
    reservoirAllowed = true; for (auto& soil : testSoil) { soil.needsWater = false; soil.moisturePct = 90; }
    rig.advance(8000); assert(pumpDurations.empty()); ++passed; }
  { Rig rig; rig.send(rig.command("first")); rig.advance(6000); rig.reports();
    auto next = rig.command("second", 8000); next.crop = CropZoneId::CHILI;
    rig.advance(2500); rig.send(next); rig.advance(10000);
    assert(pumpDurations.size() == 2 && pumpDurations[0] == 4000 && pumpDurations[1] == 8000); ++passed; }
  { Rig rig; rig.cfg.autoIrrigationEnabled = true; testSoil[0].needsWater = true; rig.advance(100);
    rig.send(rig.command("conflict")); rig.advance(7000);
    assert(pumpDurations.size() == 1);
    bool failed = false; for (const auto& record : rig.reports()) failed |= std::string(record.state) == "FAILED";
    assert(failed); ++passed; }
  { Rig rig; rig.send(rig.command("deadline")); rig.advance(1600); assert(rig.relays.isPumpOn());
    // Stop advancing the normal state machine; the separate safety loop must still stop the pump.
    for (int i = 0; i < 200; ++i) {
      testMillis += 25;
      rig.irrigation.serviceSafetyInterlocks(millis(), rig.cfg, OwnershipState::OWNED);
    }
    assert(!rig.relays.isPumpOn() && rig.irrigation.isFaultLocked());
    assert(pumpDurations.size() == 1 && pumpDurations[0] <= 4300); ++passed; }
  { Rig rig; rig.send(rig.command("flood")); rig.advance(1600);
    for (int i = 0; i < 50; ++i) {
      char id[32]; snprintf(id, sizeof(id), "busy-%d", i); rig.send(rig.command(id));
    }
    rig.advance(6000);
    bool completed = false;
    for (const auto& record : rig.reports()) completed |= std::string(record.state) == "COMPLETED";
    assert(completed && pumpDurations[0] == 4000); ++passed; }
  { Rig rig; rig.irrigation.triggerEmergencyStop("test"); auto cmd = rig.command("old-clear");
    cmd.type = CommandType::CLEAR_EMERGENCY; cmd.expiresAtMs = cmd.createdAtMs - 1;
    rig.send(cmd); assert(rig.irrigation.isEmergencyStopped()); ++passed; }
  { Rig rig; rainSuspended = true; rig.send(rig.command()); rig.advance(6000);
    assert(pumpDurations.empty()); ++passed; }
  // Exercise real SSE dechunking across every possible two-chunk boundary, including mid-JSON.
  const std::string frame = "event: put\ndata: {\"path\":\"/cmd\",\"data\":{\"state\":\"PENDING\"}}\n\n";
  for (size_t split = 1; split < frame.size(); ++split) {
    auto chunk = [](const std::string& value) { char size[20]; snprintf(size, sizeof(size), "%zx\r\n", value.size()); return size + value + "\r\n"; };
    testStreamBytes = chunk(frame.substr(0, split)) + chunk(frame.substr(split)); testStreamOffset = 0;
    CommandStream stream; std::vector<std::string> events;
    stream.service("https://test", &events, [](void* context, const String& payload, bool patch) {
      assert(!patch); static_cast<std::vector<std::string>*>(context)->push_back(payload);
    });
    assert(events.size() == 1 && events[0] == "{\"path\":\"/cmd\",\"data\":{\"state\":\"PENDING\"}}");
  }
  ++passed;
  std::cout << passed << " native controller/stream scenarios passed\n";
}
