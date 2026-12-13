// Compile the production controller and SSE parser with deterministic hardware/clock adapters.
#include "IrrigationController.h"
#include "CommandStream.h"
#include "AutoIrrigationSettings.h"
#include <esp_system.h>
#include <cassert>
#include <iostream>
#include <vector>

uint32_t testMillis = 100;
esp_reset_reason_t testResetReason = ESP_RST_POWERON;
bool reservoirAllowed = true;
bool rainSuspended = false;
SoilZoneStatus testSoil[3];
std::vector<uint32_t> pumpDurations;

void BuzzerManager::triggerEventTransition(BuzzerEventId) {}
void BuzzerManager::clearEventLatch(BuzzerEventId) {}
void BuzzerManager::setMuted(bool muted) { muted_ = muted; }
void ReservoirManager::begin() { reading_.valid = true; reading_.waterLevelPct = 80; }
bool ReservoirManager::isPumpAllowed(uint32_t) const { return reservoirAllowed; }
const char* ReservoirManager::blockReason(uint32_t) const { return "Reservoir empty"; }
bool RainWeatherManager::isIrrigationSuspendedByRain(const RuntimeConfig& cfg) const { return cfg.mode == DeviceMode::OUTDOOR && rainSuspended; }
bool RainWeatherManager::isAutoWateringAllowedByWeather(const RuntimeConfig& cfg) const { return !isIrrigationSuspendedByRain(cfg); }
const SoilZoneStatus& SoilMoistureManager::zoneStatus(CropZoneId zone) const { return testSoil[static_cast<int>(zone)]; }

struct Rig {
  RelayController relays;
  SoilMoistureManager soil;
  ReservoirManager reservoir;
  RainWeatherManager rain;
  BuzzerManager buzzer;
  EventNotificationManager events;
  IrrigationController irrigation;
  RuntimeConfig cfg;
  Rig(bool clearNvs = true, esp_reset_reason_t resetReason = ESP_RST_POWERON,
      OwnershipState bootOwner = OwnershipState::UNCLAIMED) {
    testResetReason = resetReason;
    if (clearNvs) testNvs.clear();
    testNvsWritable = true; reservoirAllowed = true; rainSuspended = false; pumpDurations.clear();
    for (auto& zone : testSoil) { zone = SoilZoneStatus{}; zone.valid = true; zone.moisturePct = 20; }
    cfg.autoIrrigationEnabled = false;
    for (auto& pin : testGpio) pin = HIGH;
    events.begin("test", "boot-a", 1);
    relays.begin(); reservoir.begin();
    irrigation.begin(&relays, &soil, &reservoir, &rain, &buzzer, &events, bootOwner);
    irrigation.setBootId("boot-a"); irrigation.setNetworkOnline(true);
    advance(3600);
  }
  ~Rig() { relays.emergencyAllOff(); }
  void advance(uint32_t duration) {
    for (uint32_t elapsed = 0; elapsed < duration; elapsed += 25) {
      advanceTestClock(25);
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
  // Actual persisted mode survives a cold boot. Legacy/corrupt state is Manual.
  {
    testNvs.clear(); testNvsWritable = true;
    RuntimeConfig cfg;
    assert(!cfg.autoIrrigationEnabled && !AutoIrrigationSettings::load(cfg));
    cfg.autoIrrigationEnabled = true;
    snprintf(cfg.autoIrrigationRequestId, sizeof(cfg.autoIrrigationRequestId), "auto-request");
    assert(AutoIrrigationSettings::save(cfg));
    RuntimeConfig reboot;
    assert(AutoIrrigationSettings::load(reboot) && reboot.autoIrrigationEnabled);
    assert(std::string(reboot.autoIrrigationRequestId) == "auto-request");
    cfg.autoIrrigationEnabled = false;
    snprintf(cfg.autoIrrigationRequestId, sizeof(cfg.autoIrrigationRequestId), "manual-request");
    assert(AutoIrrigationSettings::save(cfg));
    assert(AutoIrrigationSettings::load(reboot) && !reboot.autoIrrigationEnabled);
    assert(std::string(reboot.autoIrrigationRequestId) == "manual-request");
    testNvsWritable = false;
    cfg.autoIrrigationEnabled = true;
    assert(!AutoIrrigationSettings::save(cfg));
    assert(AutoIrrigationSettings::load(reboot) && !reboot.autoIrrigationEnabled);
    testNvsWritable = true; testNvs["mode"] = "broken";
    assert(!AutoIrrigationSettings::load(reboot) && !reboot.autoIrrigationEnabled);
    ++passed;
  }
  // Both saved modes work offline, without a cloud round trip.
  for (bool enabled : {false, true}) {
    Rig rig;
    rig.cfg.autoIrrigationEnabled = enabled;
    assert(AutoIrrigationSettings::save(rig.cfg));
    rig.cfg = RuntimeConfig{};
    assert(AutoIrrigationSettings::load(rig.cfg));
    rig.irrigation.setNetworkOnline(false);
    testSoil[0].needsWater = true;
    rig.advance(6000);
    assert(pumpDurations.size() == (enabled ? 1U : 0U));
    ++passed;
  }
  // The three crops can soak simultaneously, while each automatic pulse stays 4 s.
  {
    Rig rig;
    rig.cfg.autoIrrigationEnabled = true;
    for (auto& zone : testSoil) zone.needsWater = true;
    rig.advance(23'000);
    assert(pumpDurations == std::vector<uint32_t>(3, 4000));
    const auto remaining = [&](CropZoneId crop) { return rig.irrigation.zoneSoakRemainingMs(crop, millis()); };
    const auto tomato = remaining(CropZoneId::TOMATO);
    const auto chili = remaining(CropZoneId::CHILI);
    const auto eggplant = remaining(CropZoneId::EGGPLANT);
    assert(tomato > 0 && tomato < chili && chili < eggplant);
    rig.advance(tomato - 25);
    assert(pumpDurations.size() == 3 && !rig.relays.isPumpOn());
    assert(remaining(CropZoneId::TOMATO) == 25);
    rig.advance(25);
    assert(remaining(CropZoneId::TOMATO) == 0);
    assert(rig.irrigation.state() == IrrigationState::QUEUED);
    assert(rig.irrigation.activeZone() == CropZoneId::TOMATO);
    rig.advance(5600);
    assert(pumpDurations.size() == 4 && pumpDurations.back() == 4000);
    ++passed;
  }
  // Read the sensor again at expiry, and continue to honor rain protection.
  {
    Rig rig;
    rig.cfg.autoIrrigationEnabled = true;
    rig.cfg.mode = DeviceMode::OUTDOOR;
    testSoil[0].needsWater = true;
    rig.advance(5400);
    auto remaining = rig.irrigation.zoneSoakRemainingMs(CropZoneId::TOMATO, millis());
    assert(remaining > 179'000 && remaining <= 180'000);
    testSoil[0].moisturePct = rig.cfg.zones[0].stopThresholdPct;
    rig.advance(remaining + 100);
    assert(pumpDurations.size() == 1 && !rig.relays.isPumpOn());
    testSoil[0].moisturePct = 20;
    rainSuspended = true;
    rig.advance(2000);
    assert(!rig.relays.isPumpOn());
    rainSuspended = false;
    rig.advance(6000);
    assert(pumpDurations.size() == 2);
    ++passed;
  }
  // A warm restart restores the crop's remaining soak, and a different crop may water.
  {
    uint32_t beforeRestart = 0;
    {
      Rig rig;
      rig.cfg.autoIrrigationEnabled = true;
      testSoil[0].needsWater = true;
      rig.advance(10'000);
      beforeRestart = rig.irrigation.zoneSoakRemainingMs(CropZoneId::TOMATO, millis());
      assert(beforeRestart > 0);
    }
    Rig reboot(false, 2, OwnershipState::OWNED);
    reboot.cfg.autoIrrigationEnabled = true;
    testSoil[0].needsWater = true;
    testSoil[1].needsWater = true;
    assert(reboot.irrigation.zoneSoakRemainingMs(CropZoneId::TOMATO, millis()) == beforeRestart - 3600);
    reboot.advance(6000);
    assert(pumpDurations.size() == 1);
    assert(reboot.irrigation.zoneSoakRemainingMs(CropZoneId::CHILI, millis()) > 0);
    ++passed;
  }
  // With no retained state, an owned box waits a full window before auto watering.
  {
    testMillis = 0;
    Rig reboot(false, ESP_RST_POWERON, OwnershipState::OWNED);
    reboot.cfg.autoIrrigationEnabled = true;
    testSoil[0].needsWater = true;
    assert(reboot.irrigation.zoneSoakRemainingMs(CropZoneId::TOMATO, millis()) == 0);
    reboot.advance(180'000 - millis() - 25);
    assert(reboot.irrigation.state() == IrrigationState::IDLE_MONITORING);
    reboot.advance(25);
    assert(reboot.irrigation.state() == IrrigationState::QUEUED);
    ++passed;
  }
  // Stop during Auto must not restart any dry zone, even after reboot.
  {
    Rig rig; rig.cfg.autoIrrigationEnabled = true;
    for (auto& zone : testSoil) zone.needsWater = true;
    rig.advance(2000); assert(rig.relays.isPumpOn());
    auto stop = rig.command("auto-stop"); stop.type = CommandType::STOP_WATERING;
    rig.send(stop);
    assert(!rig.relays.isPumpOn() && rig.irrigation.isEmergencyStopped());
    rig.advance(200); assert(rig.relays.activeValveZone() != CropZoneId::NONE);
    rig.advance(400); assert(rig.relays.activeValveZone() == CropZoneId::NONE);
    rig.advance(200000); assert(pumpDurations.size() == 1);
    Rig reboot(false); reboot.cfg.autoIrrigationEnabled = true;
    for (auto& zone : testSoil) zone.needsWater = true;
    reboot.advance(200000);
    assert(reboot.irrigation.isEmergencyStopped() && pumpDurations.empty());
    assert(reboot.irrigation.clearEmergencyStop());
    reboot.advance(6000); assert(pumpDurations.size() == 1);
    ++passed;
  }
  // Receiving Auto OFF while opening/watering cancels only the automatic run.
  for (uint32_t disableAt : {500U, 2000U}) {
    Rig rig; rig.cfg.autoIrrigationEnabled = true; testSoil[0].needsWater = true;
    rig.advance(disableAt); rig.cfg.autoIrrigationEnabled = false; rig.advance(8000);
    assert(!rig.relays.isPumpOn());
    assert(pumpDurations.size() == (disableAt == 500 ? 0U : 1U));
    if (!pumpDurations.empty()) assert(pumpDurations[0] < 4000);
    ++passed;
  }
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
  { Rig rig; auto old = rig.command("before-reconnect");
    rig.irrigation.setNetworkOnline(false); rig.advance(1000); rig.irrigation.setNetworkOnline(true);
    rig.send(old); rig.advance(500);
    assert(pumpDurations.empty() && std::string(rig.reports().back().state) == "EXPIRED");
    rig.send(rig.command("after-reconnect")); rig.advance(6000);
    assert(pumpDurations.size() == 1 && pumpDurations[0] == 4000); ++passed; }
  { Rig rig; rig.send(rig.command("brief-disconnect")); rig.advance(500);
    rig.irrigation.setNetworkOnline(false); rig.irrigation.setNetworkOnline(true); rig.advance(6000);
    assert(pumpDurations.empty() && std::string(rig.reports().back().state) == "FAILED"); ++passed; }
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
    // Stop advancing the normal state machine; the relay deadline still stops the pump.
    for (int i = 0; i < 200; ++i) {
      advanceTestClock(25);
      rig.irrigation.serviceSafetyInterlocks(millis(), rig.cfg, OwnershipState::OWNED);
    }
    assert(!rig.relays.isPumpOn() && !rig.irrigation.isFaultLocked());
    assert(pumpDurations.size() == 1 && pumpDurations[0] == 4000); ++passed; }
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
  for (auto duration : {4000U, 8000U, 12000U}) {
    Rig rig; rig.send(rig.command("loop-stall", duration)); rig.advance(1600);
    assert(rig.relays.isPumpOn());
    advanceTestClock(duration - 575); // pump began 1025ms after submission
    assert(!rig.relays.isPumpOn() && testGpio[Pins::RELAY_PUMP_IN4] == HIGH);
    assert(testGpio[Pins::RELAY_TOMATO_IN1] == LOW);
    advanceTestClock(249); assert(testGpio[Pins::RELAY_TOMATO_IN1] == LOW);
    advanceTestClock(1); assert(testGpio[Pins::RELAY_TOMATO_IN1] == HIGH);
    advanceTestClock(5000); rig.advance(700);
    assert(pumpDurations.size() == 1 && pumpDurations[0] == duration);
    assert(std::string(rig.reports().back().state) == "COMPLETED"); ++passed;
  }
  { Rig rig; testTimerStartOk = false; rig.send(rig.command("timer-failure")); rig.advance(2000);
    assert(!rig.relays.isPumpOn() && testGpio[Pins::RELAY_PUMP_IN4] == HIGH);
    assert(std::string(rig.reports().back().state) == "FAILED"); testTimerStartOk = true; ++passed; }
  { Rig rig; rig.send(rig.command("relief-timer-failure")); rig.advance(1600); testTimerStartOk = false;
    advanceTestClock(6000);
    assert(!rig.relays.isPumpOn() && rig.relays.activeValveZone() == CropZoneId::NONE);
    assert(pumpDurations.size() == 1 && pumpDurations[0] == 4000); testTimerStartOk = true; ++passed; }
  { Rig rig; rig.events.clearAllForReset();
    for (int cycle = 0; cycle < 2; ++cycle) {
      assert(rig.events.enqueueEvent("IRRIGATION_STARTED", EventSeverity::INFO, "Start", "Pump on", "tomato"));
      assert(rig.events.enqueueEvent("IRRIGATION_COMPLETED", EventSeverity::INFO, "Done", "Outputs off", "tomato"));
    }
    DeviceEventRecord event; std::vector<std::string> ids;
    while (rig.events.peekNextPending(event)) { ids.emplace_back(event.eventId); rig.events.popOldestPending(); }
    assert(ids.size() == 4 && ids[0] != ids[2] && ids[1] != ids[3]); ++passed;
  }
  { Rig rig; rig.events.begin("device-name-with-27-letters!", "boot-name-with-27-letters!!!", 1);
    std::vector<std::string> ids; DeviceEventRecord event;
    for (int i = 0; i < 20; ++i) {
      rig.events.enqueueEvent("IRRIGATION_STARTED", EventSeverity::INFO, "Start", "Pump on", "tomato");
      assert(rig.events.peekNextPending(event));
      for (const auto& id : ids) assert(id != event.eventId);
      ids.emplace_back(event.eventId); rig.events.popOldestPending();
    }
    ++passed;
  }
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
