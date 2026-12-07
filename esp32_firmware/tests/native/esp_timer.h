#pragma once
#include "Arduino.h"
#include <memory>
#include <vector>
constexpr int ESP_OK = 0;
struct esp_timer_create_args_t {
  void (*callback)(void*);
  void* arg;
  const char* name;
};
struct TestTimer { esp_timer_create_args_t args; int64_t due = 0; };
using esp_timer_handle_t = TestTimer*;
inline std::vector<std::unique_ptr<TestTimer>> testTimers;
inline int64_t testClockUs = 0;
inline bool testTimerCreateOk = true;
inline bool testTimerStartOk = true;
inline int64_t esp_timer_get_time() { return testClockUs; }
inline int esp_timer_create(const esp_timer_create_args_t* args, esp_timer_handle_t* out) {
  if (!testTimerCreateOk) return -1;
  testTimers.emplace_back(new TestTimer{*args}); *out = testTimers.back().get(); return ESP_OK;
}
inline int esp_timer_stop(esp_timer_handle_t timer) { timer->due = 0; return ESP_OK; }
inline int esp_timer_start_once(esp_timer_handle_t timer, uint64_t delay) {
  if (!testTimerStartOk || timer->due) return -1;
  timer->due = testClockUs + delay; return ESP_OK;
}
// Fire the real relay callbacks even when neither production loop is serviced.
inline void advanceTestClock(uint32_t deltaMs) {
  const int64_t target = testClockUs + uint64_t(deltaMs) * 1000;
  for (;;) {
    TestTimer* next = nullptr;
    for (auto& timer : testTimers)
      if (timer->due && timer->due <= target && (!next || timer->due < next->due)) next = timer.get();
    const int64_t at = next ? next->due : target;
    testMillis += uint32_t((at - testClockUs) / 1000);
    testClockUs = at;
    if (!next) break;
    next->due = 0; next->args.callback(next->args.arg);
  }
}
