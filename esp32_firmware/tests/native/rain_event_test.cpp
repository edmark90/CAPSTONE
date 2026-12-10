#include "RainWeatherManager.h"
#include "WeatherFreshness.h"
#include <cassert>
#include <iostream>
#include <vector>

uint32_t testMillis = 100;
std::vector<uint32_t> pumpDurations;
void BuzzerManager::triggerEventTransition(BuzzerEventId) {}
void BuzzerManager::clearEventLatch(BuzzerEventId) {}

struct RainRig {
  RuntimeConfig cfg;
  RainWeatherManager rain;
  EventNotificationManager events;
  BuzzerManager buzzer;
  RainRig() {
    testNvs.clear();
    cfg.mode = DeviceMode::OUTDOOR;
    rain.begin(); events.begin("rain-test", "rain-boot", 1);
    forecast(true, 20);
  }
  void forecast(bool valid, int probability) {
    rain.updateWeatherSnapshot(valid, probability, 1800000000000ULL, 0, millis());
    rain.evaluateRainGate(millis(), cfg, buzzer, events);
  }
  void advance(bool wet, uint32_t durationMs) {
    rain.injectSimulatedRainWet(wet, true);
    for (uint32_t elapsed = 0; elapsed < durationMs; elapsed += 200) {
      testMillis += 200;
      rain.sampleRainSensor(millis(), cfg);
      rain.evaluateRainGate(millis(), cfg, buzzer, events);
    }
  }
  DeviceEventRecord pop(const char* type) {
    DeviceEventRecord event;
    assert(events.peekNextPending(event));
    assert(std::string(event.type) == type);
    events.popOldestPending();
    return event;
  }
};

int main() {
  const uint64_t fetched = 1800000000000ULL;
  const uint32_t ttl = Config::DEFAULT_WEATHER_MAX_AGE_MS;
  assert(weatherTimestampsFresh(fetched, fetched + ttl, fetched + 1000, ttl));
  assert(!weatherTimestampsFresh(fetched, fetched + ttl, fetched + ttl, ttl));
  assert(!weatherTimestampsFresh(fetched, fetched + ttl, fetched - 1, ttl));
  assert(!weatherTimestampsFresh(fetched, fetched + ttl + 1, fetched, ttl));
  assert(!weatherTimestampsFresh(fetched, fetched + ttl, 0, ttl));
  assert(!weatherTimestampsFresh(fetched, 0, fetched, ttl));
  // Closed/offline phone: expired high forecast cannot hold a dry device suspended.
  { RainRig rig; rig.forecast(true, 80);
    rig.advance(true, 30200);
    assert(rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    testMillis += ttl + 1;
    rig.advance(false, 300200);
    assert(!rig.rain.weather().fresh);
    assert(!rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    assert(rig.rain.isAutoWateringAllowedByWeather(rig.cfg));
  }

  { RainRig rig;
    rig.advance(true, 2800); assert(rig.events.pendingCount() == 0);
    rig.advance(true, 200);
    assert(rig.pop("RAIN_SENSOR_WET").severity == EventSeverity::INFO);
    assert(!rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    rig.advance(true, 40000); assert(rig.events.pendingCount() == 0);
    rig.forecast(true, 80);
    assert(rig.pop("RAIN_SUSPENSION_STARTED").severity == EventSeverity::CRITICAL);
    assert(rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    rig.advance(true, 60000); assert(rig.events.pendingCount() == 0);
    rig.advance(false, 299800); assert(rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    rig.advance(false, 200); rig.pop("RAIN_SUSPENSION_CLEARED");
    assert(!rig.rain.isIrrigationSuspendedByRain(rig.cfg));
  }
  { RainRig rig; rig.forecast(true, 80); rig.pop("FORECAST_RAIN_RISK");
    rig.advance(true, 29800); assert(rig.events.pendingCount() == 0);
    rig.advance(true, 200); rig.pop("RAIN_SUSPENSION_STARTED");
    RainWeatherManager reboot; reboot.begin();
    assert(reboot.isIrrigationSuspendedByRain(rig.cfg));
  }
  { RainRig rig; rig.forecast(false, -1);
    rig.advance(true, 3000); assert(rig.events.pendingCount() == 0);
    rig.advance(true, 27000);
    assert(rig.pop("RAIN_SUSPENSION_STARTED").severity == EventSeverity::WARNING);
    assert(rig.rain.isIrrigationSuspendedByRain(rig.cfg));
    rig.advance(true, 60000); assert(rig.events.pendingCount() == 0);
  }
  { RainRig rig; rig.cfg.mode = DeviceMode::INDOOR;
    rig.advance(true, 35000);
    assert(rig.events.pendingCount() == 0 && !rig.rain.isIrrigationSuspendedByRain(rig.cfg));
  }
  std::cout << "5 production rain-event scenarios and 6 timestamp checks passed (splash, suspension, offline fallback, recovery/reboot, Indoor)\n";
}
